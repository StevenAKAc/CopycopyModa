package com.purecopy.reader.source.copymanga

import android.util.Base64
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.network.CopyMangaDefaults
import com.purecopy.reader.core.network.HostHealthManager
import com.purecopy.reader.core.network.NetworkClientManager
import com.purecopy.reader.core.network.WebViewFallbackExtractor
import com.purecopy.reader.core.text.ChineseConverter
import com.purecopy.reader.core.time.FriendlyTime
import com.purecopy.reader.domain.model.AudienceType
import com.purecopy.reader.domain.model.ChapterGroupMeta
import com.purecopy.reader.domain.model.ChapterItem
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.CopyUserProfile
import com.purecopy.reader.domain.model.FilterOptions
import com.purecopy.reader.domain.model.FilterParams
import com.purecopy.reader.domain.model.HomeFeed
import com.purecopy.reader.domain.model.HomeSection
import com.purecopy.reader.domain.model.MangaChapterContent
import com.purecopy.reader.domain.model.MangaPage
import com.purecopy.reader.domain.model.NovelBlock
import com.purecopy.reader.domain.model.NovelChapterContent
import com.purecopy.reader.domain.model.PagedResult
import com.purecopy.reader.domain.model.RankDateType
import com.purecopy.reader.domain.model.TagItem
import com.purecopy.reader.domain.model.WorkDetail
import com.purecopy.reader.domain.model.WorkSummary
import com.purecopy.reader.domain.source.ContentSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

private class TtlCache<K, V>(private val ttlMs: Long, private val maxSize: Int = 128) {
    private data class Entry<V>(val value: V, val expiresAt: Long)

    private val map = ConcurrentHashMap<K, Entry<V>>()

    fun get(key: K): V? {
        val e = map[key] ?: return null
        if (System.currentTimeMillis() > e.expiresAt) {
            map.remove(key)
            return null
        }
        return e.value
    }

    fun put(key: K, value: V) {
        if (map.size >= maxSize) {
            val now = System.currentTimeMillis()
            map.entries.removeIf { it.value.expiresAt < now }
            if (map.size >= maxSize) map.clear()
        }
        map[key] = Entry(value, System.currentTimeMillis() + ttlMs)
    }
}

@Singleton
class CopyMangaSource @Inject constructor(
    private val clientManager: NetworkClientManager,
    private val hostHealth: HostHealthManager,
    private val prefs: AppPreferencesRepository,
    private val webFallback: WebViewFallbackExtractor,
) : ContentSource {

    override val sourceId: String = "copymanga"
    override val displayName: String = "拷贝漫画"

    private val filterCache = TtlCache<String, FilterOptions>(30 * 60 * 1000L, 16)
    private val detailCache = TtlCache<String, WorkDetail>(5 * 60 * 1000L, 128)
    private val chaptersCache = TtlCache<String, List<ChapterItem>>(5 * 60 * 1000L, 128)
    private val mangaPagesCache = TtlCache<String, MangaChapterContent>(20 * 60 * 1000L, 64)
    private val novelContentCache = TtlCache<String, NovelChapterContent>(20 * 60 * 1000L, 32)
    private val webHtmlCache = TtlCache<String, String>(60 * 1000L, 32)

    private suspend fun isT2S(): Boolean = prefs.current().convertTraditionalToSimplified
    private suspend fun isNovelT2S(): Boolean = prefs.current().novelConvertT2S
    private suspend fun apiHost(): String = prefs.current().apiHost
    private suspend fun webHost(): String = prefs.current().webHost

    /**
     * Ultra-fast HOT manga mirror channel (6 direct-accessible mirror nodes, ~450ms JSON).
     * Starts immediately on the healthiest mirror with ZERO wasted pre-probe RTT.
     */
    private suspend fun hotGet(
        path: String,
        params: Map<String, String> = emptyMap(),
    ): JsonObject = executeJsonGet(
        client = clientManager.hotClient,
        candidates = hostHealth.orderedCandidates(
            CopyMangaDefaults.HOT_MANGA_HOSTS.first(),
            CopyMangaDefaults.HOT_MANGA_HOSTS,
        ).take(3),
        path = path,
        params = params,
        addDefaultPlatform = false,
        overrideToken = null,
        persistWinnerAsCopyHost = false,
    )

    /**
     * Official CopyManga API v3 channel (default api.copy202601.com, ~320ms).
     * Used for light novels, ranks, account login/collections, and fallback.
     */
    private suspend fun apiGet(
        path: String,
        params: Map<String, String> = emptyMap(),
        overrideToken: String? = null,
    ): JsonObject {
        val primary = apiHost()
        return executeJsonGet(
            client = clientManager.apiClient,
            candidates = hostHealth.orderedCandidates(primary, CopyMangaDefaults.PRESET_API_HOSTS).take(3),
            path = path,
            params = params,
            addDefaultPlatform = true,
            overrideToken = overrideToken,
            persistWinnerAsCopyHost = true,
        )
    }

    private suspend fun executeJsonGet(
        client: OkHttpClient,
        candidates: List<String>,
        path: String,
        params: Map<String, String>,
        addDefaultPlatform: Boolean,
        overrideToken: String?,
        persistWinnerAsCopyHost: Boolean,
    ): JsonObject = withContext(Dispatchers.IO) {
        val primary = candidates.firstOrNull().orEmpty()
        var lastError: Throwable? = null

        for (host in candidates) {
            val start = System.nanoTime()
            try {
                val urlBuilder = "https://$host$path".toHttpUrlOrNull()?.newBuilder()
                    ?: throw IOException("无效域名: $host")
                if (addDefaultPlatform && !params.containsKey("platform")) {
                    urlBuilder.addQueryParameter("platform", "3")
                }
                params.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

                val reqBuilder = Request.Builder().url(urlBuilder.build()).get()
                if (overrideToken != null) {
                    reqBuilder.header("Authorization", "Token $overrideToken")
                }

                val body = client.newCall(reqBuilder.build()).execute().use { resp ->
                    val str = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful && str.trimStart().startsWith("<")) {
                        throw IOException("节点 $host 维护或限流 (HTTP ${resp.code})")
                    }
                    if (str.isBlank()) {
                        throw IOException("节点 $host 无响应 (HTTP ${resp.code})")
                    }
                    str
                }
                val parsed = CopyMangaParser.unwrapResults(body)
                val latencyMs = (System.nanoTime() - start) / 1_000_000L
                hostHealth.markHealthy(host, latencyMs)
                if (persistWinnerAsCopyHost && host != primary) {
                    prefs.updateActiveApiHost(host)
                }
                return@withContext parsed
            } catch (apiErr: CopyApiException) {
                hostHealth.markHealthy(host)
                throw apiErr
            } catch (ioErr: Throwable) {
                hostHealth.markFailed(host)
                lastError = ioErr
            }
        }
        throw IOException(buildFriendlyNetworkError(lastError), lastError)
    }

    private fun buildFriendlyNetworkError(err: Throwable?): String {
        val raw = err?.localizedMessage.orEmpty()
        return when {
            raw.contains("CertPathValidatorException", ignoreCase = true) ||
                raw.contains("SSL", ignoreCase = true) ->
                "HTTPS 证书校验失败，请到「我的 -> 网络工具箱」一键测速或开启「允许代理/自签证书」"
            raw.contains("timeout", ignoreCase = true) || raw.contains("reset", ignoreCase = true) ->
                "网络超时或连接重置（$raw），可重试或到「我的 -> 网络工具箱」一键测速"
            raw.isNotBlank() -> "网络请求失败：$raw"
            else -> "所有节点均不可达，请检查网络后重试"
        }
    }

    private suspend fun fetchContentBytes(url: String): ByteArray = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).get().build()
        clientManager.contentClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("内容下载失败 (HTTP ${resp.code})")
            }
            resp.body?.bytes() ?: throw IOException("响应内容为空")
        }
    }

    override suspend fun getHome(type: ContentType): HomeFeed {
        val t2s = isT2S()
        return when (type) {
            ContentType.MANGA -> loadMangaHomeFast(t2s)
            ContentType.NOVEL -> coroutineScope {
                val popularDeferred = async {
                    apiGet("/api/v3/books", mapOf("ordering" to "-popular", "limit" to "18", "offset" to "0"))
                }
                val latestDeferred = async {
                    apiGet("/api/v3/books", mapOf("ordering" to "-datetime_updated", "limit" to "18", "offset" to "0"))
                }
                val pop = CopyMangaParser.parsePagedSummaries(popularDeferred.await(), ContentType.NOVEL, null, 0, 18, t2s)
                val latest = CopyMangaParser.parsePagedSummaries(latestDeferred.await(), ContentType.NOVEL, null, 0, 18, t2s)
                HomeFeed(
                    banners = pop.items.take(8),
                    sections = listOf(
                        HomeSection("novel_popular", "人气推荐", pop.items),
                        HomeSection("novel_latest", "最近更新", latest.items),
                    ),
                )
            }
        }
    }

    /**
     * Uses the ultra-fast HOT channel (~450ms) for real horizontal editorial banners + recommendations
     * + latest updates + popular comics, falling back to COPY channel if HOT is unreachable.
     */
    private suspend fun loadMangaHomeFast(t2s: Boolean): HomeFeed = coroutineScope {
        val discoverDef = async {
            runCatching {
                val r = hotGet("/api/v3/h5/discoverIndex/freeComic", mapOf("platform" to "3", "_update" to "true"))
                CopyMangaParser.parseMangaHome(r, t2s)
            }.getOrNull()
        }
        val recsDef = async {
            runCatching {
                val r = hotGet("/api/v3/recs", mapOf("pos" to "2201202", "limit" to "12", "offset" to "0", "free_type" to "1"))
                CopyMangaParser.parsePagedSummaries(r, ContentType.MANGA, "comic", 0, 12, t2s).items
            }.recoverCatching {
                val r = apiGet("/api/v3/recs", mapOf("pos" to "3200102", "limit" to "12", "offset" to "0"))
                CopyMangaParser.parsePagedSummaries(r, ContentType.MANGA, "comic", 0, 12, t2s).items
            }.getOrDefault(emptyList())
        }
        val newestDef = async {
            runCatching {
                val r = hotGet("/api/v3/comics", mapOf("free_type" to "1", "ordering" to "-datetime_updated", "limit" to "12", "offset" to "0"))
                CopyMangaParser.parsePagedSummaries(r, ContentType.MANGA, null, 0, 12, t2s).items
            }.recoverCatching {
                val r = apiGet("/api/v3/update/newest", mapOf("date" to "", "limit" to "12", "offset" to "0"))
                CopyMangaParser.parsePagedSummaries(r, ContentType.MANGA, "comic", 0, 12, t2s).items
            }.getOrDefault(emptyList())
        }
        val popularDef = async {
            runCatching {
                val r = hotGet("/api/v3/comics", mapOf("free_type" to "1", "ordering" to "-popular", "limit" to "12", "offset" to "0"))
                CopyMangaParser.parsePagedSummaries(r, ContentType.MANGA, null, 0, 12, t2s).items
            }.recoverCatching {
                val r = apiGet("/api/v3/comics", mapOf("free_type" to "1", "ordering" to "-popular", "limit" to "12", "offset" to "0"))
                CopyMangaParser.parsePagedSummaries(r, ContentType.MANGA, null, 0, 12, t2s).items
            }.getOrDefault(emptyList())
        }
        val finishDef = async {
            runCatching {
                val r = apiGet("/api/v3/comics", mapOf("top" to "finish", "ordering" to "-datetime_updated", "free_type" to "1", "limit" to "12", "offset" to "0"))
                CopyMangaParser.parsePagedSummaries(r, ContentType.MANGA, null, 0, 12, t2s).items
            }.getOrDefault(emptyList())
        }

        val discover = discoverDef.await()
        val recs = recsDef.await()
        val newest = newestDef.await()
        val popular = popularDef.await()
        val finish = finishDef.await()

        val sections = buildList {
            if (recs.isNotEmpty()) add(HomeSection("manga_recs", "推荐", recs))
            if (newest.isNotEmpty()) add(HomeSection("manga_newest", "最新更新", newest))
            if (popular.isNotEmpty()) add(HomeSection("manga_popular", "热门人气", popular))
            if (finish.isNotEmpty()) add(HomeSection("manga_finish", "完结佳作", finish))
        }
        if (sections.isEmpty()) {
            throw IOException("首页加载超时，请重试或到「我的 -> 网络工具箱」一键测速")
        }

        // Prefer real horizontal editorial banners from discoverIndex; pad with top recs if fewer than 3
        val editorialBanners = discover?.banners.orEmpty()
        val finalBanners = if (editorialBanners.size >= 2) {
            editorialBanners + recs.filter { r -> editorialBanners.none { it.pathWord == r.pathWord } }.take(4)
        } else {
            (editorialBanners + recs.ifEmpty { popular }).distinctBy { it.pathWord }.take(6)
        }

        HomeFeed(banners = finalBanners, sections = sections)
    }

    override suspend fun getHomeSectionMore(
        sectionKey: String,
        offset: Int,
        limit: Int,
    ): PagedResult<WorkSummary> {
        val t2s = isT2S()
        return when (sectionKey) {
            "manga_recs" -> {
                val r = runCatching {
                    hotGet("/api/v3/recs", mapOf("pos" to "2201202", "limit" to limit.toString(), "offset" to offset.toString(), "free_type" to "1"))
                }.getOrElse {
                    apiGet("/api/v3/recs", mapOf("pos" to "3200102", "limit" to limit.toString(), "offset" to offset.toString()))
                }
                CopyMangaParser.parsePagedSummaries(r, ContentType.MANGA, "comic", offset, limit, t2s)
            }
            "manga_newest" -> {
                val r = runCatching {
                    hotGet("/api/v3/comics", mapOf("free_type" to "1", "ordering" to "-datetime_updated", "limit" to limit.toString(), "offset" to offset.toString()))
                }.getOrElse {
                    apiGet("/api/v3/comics", mapOf("free_type" to "1", "ordering" to "-datetime_updated", "limit" to limit.toString(), "offset" to offset.toString()))
                }
                CopyMangaParser.parsePagedSummaries(r, ContentType.MANGA, null, offset, limit, t2s)
            }
            "manga_popular" -> {
                val r = runCatching {
                    hotGet("/api/v3/comics", mapOf("free_type" to "1", "ordering" to "-popular", "limit" to limit.toString(), "offset" to offset.toString()))
                }.getOrElse {
                    apiGet("/api/v3/comics", mapOf("free_type" to "1", "ordering" to "-popular", "limit" to limit.toString(), "offset" to offset.toString()))
                }
                CopyMangaParser.parsePagedSummaries(r, ContentType.MANGA, null, offset, limit, t2s)
            }
            "manga_finish" -> {
                val r = apiGet("/api/v3/comics", mapOf("top" to "finish", "ordering" to "-datetime_updated", "free_type" to "1", "limit" to limit.toString(), "offset" to offset.toString()))
                CopyMangaParser.parsePagedSummaries(r, ContentType.MANGA, null, offset, limit, t2s)
            }
            "manga_rank" -> {
                val r = apiGet("/api/v3/ranks", mapOf("type" to "1", "date_type" to "day", "audience_type" to "male", "limit" to limit.toString(), "offset" to offset.toString()))
                CopyMangaParser.parsePagedSummaries(r, ContentType.MANGA, "comic", offset, limit, t2s)
            }
            "novel_latest" -> {
                val r = apiGet("/api/v3/books", mapOf("ordering" to "-datetime_updated", "limit" to limit.toString(), "offset" to offset.toString()))
                CopyMangaParser.parsePagedSummaries(r, ContentType.NOVEL, null, offset, limit, t2s)
            }
            else -> {
                val r = apiGet("/api/v3/books", mapOf("ordering" to "-popular", "limit" to limit.toString(), "offset" to offset.toString()))
                CopyMangaParser.parsePagedSummaries(r, ContentType.NOVEL, null, offset, limit, t2s)
            }
        }
    }

    override suspend fun getFilterOptions(type: ContentType): FilterOptions {
        val t2s = isT2S()
        val cacheKey = "${type.name}:$t2s"
        filterCache.get(cacheKey)?.let { return it }

        val options = when (type) {
            ContentType.MANGA -> {
                runCatching {
                    val r = hotGet("/api/v3/theme/comic/count", mapOf("free_type" to "1", "limit" to "500", "offset" to "0", "_update" to "true"))
                    FilterOptions(themes = listOf(TagItem("全部", "")) + CopyMangaParser.parseTags(r, t2s))
                }.getOrElse {
                    val r = apiGet("/api/v3/h5/filter/comic/tags", mapOf("type" to "1"))
                    CopyMangaParser.parseMangaFilterOptions(r, t2s)
                }
            }
            ContentType.NOVEL -> {
                val results = apiGet(
                    "/api/v3/theme/book/count",
                    mapOf("free_type" to "1", "limit" to "500", "offset" to "0"),
                )
                val themes = listOf(TagItem("全部", "")) + CopyMangaParser.parseTags(results, t2s)
                FilterOptions(
                    themes = themes,
                    regions = listOf(TagItem("全部", "")),
                    orderings = listOf(
                        TagItem("最热门", "-popular"),
                        TagItem("最新更新", "-datetime_updated"),
                    ),
                )
            }
        }
        filterCache.put(cacheKey, options)
        return options
    }

    override suspend fun filterWorks(
        type: ContentType,
        filter: FilterParams,
        offset: Int,
        limit: Int,
    ): PagedResult<WorkSummary> {
        val t2s = isT2S()
        val params = mutableMapOf(
            "ordering" to filter.ordering,
            "limit" to limit.toString(),
            "offset" to offset.toString(),
        )
        // Verified against the live v3 API: `theme` is SINGLE-valued. Sending a comma
        // separated list ("a,b") returns 0 results and repeating the parameter only keeps
        // the last value. Multi-tag AND therefore has to be composed by the caller
        // (see CategoryViewModel), this layer always filters by the first theme.
        val themes = filter.themes.filter { it.isNotBlank() }.distinct()
        if (themes.isNotEmpty()) params["theme"] = themes.first()

        return when (type) {
            ContentType.MANGA -> {
                params["free_type"] = "1"
                val results = if (filter.top.isBlank()) {
                    runCatching { hotGet("/api/v3/comics", params) }
                        .getOrElse { apiGet("/api/v3/comics", params) }
                } else {
                    params["top"] = filter.top
                    apiGet("/api/v3/comics", params)
                }
                CopyMangaParser.parsePagedSummaries(results, ContentType.MANGA, null, offset, limit, t2s)
            }
            ContentType.NOVEL -> {
                val results = apiGet("/api/v3/books", params)
                CopyMangaParser.parsePagedSummaries(results, ContentType.NOVEL, null, offset, limit, t2s)
            }
        }
    }

    override suspend fun getRanks(
        type: ContentType,
        dateType: RankDateType,
        audienceType: AudienceType,
        offset: Int,
        limit: Int,
    ): PagedResult<WorkSummary> {
        val t2s = isT2S()
        return when (type) {
            ContentType.MANGA -> {
                val results = apiGet(
                    "/api/v3/ranks",
                    mapOf(
                        "type" to "1",
                        "date_type" to dateType.apiValue,
                        "audience_type" to audienceType.apiValue,
                        "limit" to limit.toString(),
                        "offset" to offset.toString(),
                    ),
                )
                CopyMangaParser.parsePagedSummaries(results, ContentType.MANGA, "comic", offset, limit, t2s)
            }
            ContentType.NOVEL -> {
                val ordering = if (dateType == RankDateType.DAY || dateType == RankDateType.WEEK) {
                    "-datetime_updated"
                } else {
                    "-popular"
                }
                val results = apiGet(
                    "/api/v3/books",
                    mapOf(
                        "ordering" to ordering,
                        "limit" to limit.toString(),
                        "offset" to offset.toString(),
                    ),
                )
                CopyMangaParser.parsePagedSummaries(results, ContentType.NOVEL, null, offset, limit, t2s)
            }
        }
    }

    override suspend fun search(
        type: ContentType,
        keyword: String,
        offset: Int,
        limit: Int,
    ): PagedResult<WorkSummary> {
        val q = keyword.trim()
        if (q.isEmpty()) return PagedResult(emptyList(), 0, offset, limit)
        val t2s = isT2S()
        return when (type) {
            ContentType.MANGA -> {
                val params = mapOf(
                    "platform" to "3",
                    "q" to q,
                    "limit" to limit.toString(),
                    "offset" to offset.toString(),
                    "free_type" to "1",
                    "_update" to "true",
                )
                val results = runCatching { hotGet("/api/v3/search/comic", params) }
                    .getOrElse { apiGet("/api/v3/search/comic", params) }
                CopyMangaParser.parsePagedSummaries(results, ContentType.MANGA, null, offset, limit, t2s)
            }
            ContentType.NOVEL -> {
                val results = apiGet(
                    "/api/v3/search/books",
                    mapOf(
                        "q" to q,
                        "q_type" to "",
                        "limit" to limit.toString(),
                        "offset" to offset.toString(),
                    ),
                )
                CopyMangaParser.parsePagedSummaries(results, ContentType.NOVEL, null, offset, limit, t2s)
            }
        }
    }

    override suspend fun getWorkDetail(
        type: ContentType,
        pathWord: String,
        forceRefresh: Boolean,
    ): WorkDetail {
        val t2s = isT2S()
        val cacheKey = "${type.name}:$pathWord:$t2s"
        if (!forceRefresh) detailCache.get(cacheKey)?.let { return it }

        val encoded = encodePath(pathWord)
        val detail = when (type) {
            ContentType.MANGA -> {
                // Fast HOT channel first (~450ms direct JSON with ALL groups), fallback to COPY API -> Web HTML
                val fast = runCatching {
                    val r = hotGet("/api/v3/comic2/$encoded", mapOf("platform" to "3"))
                    CopyMangaParser.parseMangaDetail(r, t2s)
                }.getOrNull()
                // 镜像偶发只回精简详情（状态 / 更新时间是空串）：补一次官方接口。
                // 缺「最近更新」也补：否则详情页那一行时有时无，只能靠目录时间硬撑
                val official = if (fast == null || fast.statusDisplay.isBlank() || !fast.hasUpdateTime()) {
                    runCatching {
                        val r = apiGet("/api/v3/comic2/$encoded")
                        CopyMangaParser.parseMangaDetail(r, t2s)
                    }.getOrNull()
                } else {
                    null
                }
                val candidates = listOfNotNull(fast, official)
                // 优先「状态与时间都有」的那份，其次任意一份，最后才走网页兜底
                candidates.firstOrNull { !it.looksThin() && it.hasUpdateTime() }
                    ?: candidates.firstOrNull { !it.looksThin() }
                    ?: fast
                    ?: official
                    ?: fetchMangaDetailFromWeb(pathWord, t2s)
            }
            ContentType.NOVEL -> {
                val results = apiGet("/api/v3/book/$encoded")
                CopyMangaParser.parseNovelDetail(results, t2s)
            }
        }
        // 缺时间的详情不进 5 分钟内存缓存：否则退出再进来还是同一份，
        // 用户看到的就是「最近更新一直不出来，重进也没用」。
        if (!detail.looksThin() && detail.hasUpdateTime()) {
            detailCache.put(cacheKey, detail)
        }
        return detail
    }

    /** 状态与更新时间都空，说明这份详情大概率来自降级/兜底解析。 */
    private fun WorkDetail.looksThin(): Boolean =
        statusDisplay.isBlank() && updatedAt.isBlank()

    /** 时间字段是不是一个真能解析的日期（格式差异也算有）。 */
    private fun WorkDetail.hasUpdateTime(): Boolean = FriendlyTime.isUsableDate(updatedAt)

    /**
     * 网页端改版后旧的 class 选择器已经失效，这里按优先级尝试多种写法，
     * 覆盖 SSR 页面、SPA 内联 JSON 与 og:image 三种来源（issue：详情页封面空白）。
     */
    private fun extractCoverFromHtml(html: String): String {
        val patterns = listOf(
            """class="[^"]*(?:comicParticulars-left-img|comicCover|comic-cover|cover)[^"]*"[\s\S]{0,300}?(?:data-src|data-original|src)="([^"]+)""",
            """<meta\s+(?:property|name)="og:image"\s+content="([^"]+)""",
            """"(?:cover|coverUrl|cover_url|image|img)"\s*:\s*"(https?://[^"]+?)""",
            """(https?://[^"'\s]+?/(?:cover|cover_img)/[^"'\s]+?\.(?:jpg|jpeg|png|webp))""",
        )
        for (pattern in patterns) {
            val candidate = Regex(pattern).find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (candidate.startsWith("http") && !candidate.contains("logo") && !candidate.contains("favicon")) {
                return candidate
            }
        }
        return ""
    }

    private suspend fun fetchMangaDetailFromWeb(pathWord: String, t2s: Boolean): WorkDetail = withContext(Dispatchers.IO) {
        val html = fetchWebHtml("/comic/${encodePath(pathWord)}")
        val title = Regex("""<h6[^>]*title="([^"]+)"[^>]*>""")
            .find(html)?.groupValues?.getOrNull(1)
            ?: Regex("""<title>([^<]+)</title>""").find(html)?.groupValues?.getOrNull(1)?.substringBefore("-")?.trim()
            ?: pathWord
        val cover = extractCoverFromHtml(html).ifBlank { CoverMemo.get(pathWord) }
        val brief = Regex("""class="intro"[^>]*>([\s\S]*?)</p>""")
            .find(html)?.groupValues?.getOrNull(1)
            ?.replace(Regex("<[^>]+>"), "")?.trim().orEmpty()
        val authors = Regex("""/author/([^/"]+)[^>]*>([^<]+)<""")
            .findAll(html)
            .map { TagItem(ChineseConverter.toSimplified(it.groupValues[2].trim(), t2s), it.groupValues[1]) }
            .distinctBy { it.pathWord }
            .toList()
        WorkDetail(
            contentType = ContentType.MANGA,
            pathWord = pathWord,
            title = ChineseConverter.toSimplified(title, t2s),
            cover = cover,
            brief = ChineseConverter.toSimplified(brief, t2s),
            authors = authors,
            groups = listOf(ChapterGroupMeta("default", "默认")),
        )
    }

    override suspend fun getChapters(
        type: ContentType,
        pathWord: String,
        groupPathWord: String,
    ): List<ChapterItem> {
        val t2s = isT2S()
        val cacheKey = "${type.name}:$pathWord:$groupPathWord:$t2s"
        chaptersCache.get(cacheKey)?.let { return it }

        val encoded = encodePath(pathWord)
        val encodedGroup = encodePath(groupPathWord)
        val result = when (type) {
            ContentType.MANGA -> {
                // Fast HOT channel first (~450ms for all chapters)
                val hotList = runCatching {
                    val all = mutableListOf<ChapterItem>()
                    var offset = 0
                    val limit = 100
                    while (true) {
                        val r = hotGet(
                            "/api/v3/comic/$encoded/group/$encodedGroup/chapters",
                            mapOf("limit" to limit.toString(), "offset" to offset.toString()),
                        )
                        val (batch, total) = CopyMangaParser.parseMangaChapters(r, groupPathWord, t2s)
                        all.addAll(batch)
                        if (batch.isEmpty() || all.size >= total || batch.size < limit) break
                        offset += batch.size
                    }
                    all
                }.getOrDefault(emptyList())

                if (hotList.isNotEmpty()) {
                    hotList
                } else {
                    val apiList = runCatching {
                        val all = mutableListOf<ChapterItem>()
                        var offset = 0
                        val limit = 100
                        while (true) {
                            val r = apiGet(
                                "/api/v3/comic/$encoded/group/$encodedGroup/chapters",
                                mapOf("limit" to limit.toString(), "offset" to offset.toString()),
                            )
                            val (batch, total) = CopyMangaParser.parseMangaChapters(r, groupPathWord, t2s)
                            all.addAll(batch)
                            if (batch.isEmpty() || all.size >= total || batch.size < limit) break
                            offset += batch.size
                        }
                        all
                    }.getOrDefault(emptyList())

                    if (apiList.isNotEmpty()) apiList else fetchMangaChaptersFromWeb(pathWord, groupPathWord, t2s)
                }
            }
            ContentType.NOVEL -> {
                val results = apiGet("/api/v3/book/$encoded/volumes")
                CopyMangaParser.parseNovelVolumes(results, t2s)
            }
        }
        if (result.isNotEmpty()) {
            chaptersCache.put(cacheKey, result)
        }
        return result
    }

    private suspend fun fetchMangaChaptersFromWeb(
        pathWord: String,
        groupPathWord: String,
        t2s: Boolean,
    ): List<ChapterItem> = withContext(Dispatchers.IO) {
        val encoded = encodePath(pathWord)
        val html = fetchWebHtml("/comic/$encoded")
        val ccz = Regex("""(?:var|let|const)\s+ccz\s*=\s*['"]([^'"]+)['"]""")
            .find(html)?.groupValues?.getOrNull(1) ?: return@withContext emptyList()
        val dntTag = Regex("""<[^>]+id\s*=\s*['"]dnt['"][^>]*>""", RegexOption.IGNORE_CASE)
            .find(html)?.value.orEmpty()
        val dnts = Regex("""value\s*=\s*['"]([0-9]+)['"]""", RegexOption.IGNORE_CASE)
            .find(dntTag)?.groupValues?.getOrNull(1).orEmpty()

        val host = webHost()
        val req = Request.Builder()
            .url("https://$host/comicdetail/$encoded/chapters")
            .get()
            .header("User-Agent", WEB_USER_AGENT)
            .header("Referer", "https://$host/comic/$encoded")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("dnts", dnts)
            .header("Accept", "*/*")
            .build()

        val rawBody = clientManager.webClient.newCall(req).execute().use { resp ->
            resp.body?.string().orEmpty()
        }
        val root = CopyMangaParser.json.parseToJsonElement(rawBody).jsonObject
        val resultsElem = root["results"] ?: return@withContext emptyList()
        val catalogObj = if (resultsElem is JsonObject) {
            resultsElem
        } else {
            val cipher = resultsElem.jsonPrimitive.content
            val plain = if (cipher.trimStart().startsWith("{")) {
                cipher
            } else {
                CopyMangaDefaults.decryptCopyWebAes(cipher, ccz)
            }
            CopyMangaParser.json.parseToJsonElement(plain).jsonObject
        }

        val groupsObj = catalogObj["groups"] as? JsonObject ?: return@withContext emptyList()
        val targetGroup = (groupsObj[groupPathWord] as? JsonObject)
            ?: (groupsObj.values.firstOrNull() as? JsonObject)
            ?: return@withContext emptyList()
        val arr = targetGroup["chapters"] as? JsonArray ?: return@withContext emptyList()
        val ids = arr.mapNotNull { (it as? JsonObject)?.get("id")?.jsonPrimitive?.content }
        arr.mapIndexedNotNull { idx, elem ->
            val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
            val id = obj["id"]?.jsonPrimitive?.content ?: return@mapIndexedNotNull null
            val name = obj["name"]?.jsonPrimitive?.content.orEmpty()
            ChapterItem(
                id = id,
                name = ChineseConverter.toSimplified(name, t2s),
                index = idx,
                groupPathWord = groupPathWord,
                prevId = ids.getOrNull(idx - 1),
                nextId = ids.getOrNull(idx + 1),
                // 网页目录里有时带时间字段：有就带上，作品级时间缺失时能顶一下
                updatedAt = obj["datetime_created"]?.jsonPrimitive?.content
                    ?: obj["datetime_updated"]?.jsonPrimitive?.content
                    ?: "",
            )
        }
    }

    override suspend fun getMangaChapterContent(
        pathWord: String,
        chapterId: String,
    ): MangaChapterContent {
        val cacheKey = "$pathWord:$chapterId"
        mangaPagesCache.get(cacheKey)?.let { return it }

        val t2s = isT2S()
        val encoded = encodePath(pathWord)
        val chap = encodePath(chapterId)

        // 1) Ultra-fast HOT channel (~500ms direct JSON with all WebP pages + prev/next)
        val fromHot = runCatching {
            val r = hotGet("/api/v3/comic/$encoded/chapter/$chap", mapOf("platform" to "3"))
            CopyMangaParser.parseMangaChapterDetail(r, t2s)
        }.getOrNull()

        if (fromHot != null && fromHot.pages.isNotEmpty()) {
            mangaPagesCache.put(cacheKey, fromHot)
            return fromHot
        }

        // 2) Fallback: Copy API v3
        val fromApi = runCatching {
            val results = apiGet("/api/v3/comic/$encoded/chapter2/$chap", overrideToken = "")
            CopyMangaParser.parseMangaChapterDetail(results, t2s)
        }.recoverCatching {
            val results = apiGet("/api/v3/comic/$encoded/chapter/$chap")
            CopyMangaParser.parseMangaChapterDetail(results, t2s)
        }.getOrNull()

        if (fromApi != null && fromApi.pages.isNotEmpty()) {
            mangaPagesCache.put(cacheKey, fromApi)
            return fromApi
        }

        // 3) Fallback: Web AES decrypt
        val fromWeb = runCatching { fetchMangaChapterFromWeb(pathWord, chapterId, t2s) }.getOrNull()
        if (fromWeb != null && fromWeb.pages.isNotEmpty()) {
            mangaPagesCache.put(cacheKey, fromWeb)
            return fromWeb
        }

        // 4) Last resort: Ad-blocked WebView
        if (prefs.current().enableWebViewFallback) {
            val rawUrls = webFallback.fetchRenderedText(
                url = "https://${webHost()}/comic/$encoded/chapter/$chap",
                jsExtractScript = "Array.from(document.querySelectorAll('img.lazyload, .comicContent-list img')).map(i => i.getAttribute('data-src') || i.src).filter(Boolean).join('\\n')",
            )
            val urls = rawUrls?.lines()?.map { it.trim() }?.filter { it.startsWith("http") }.orEmpty()
            if (urls.isNotEmpty()) {
                val res = MangaChapterContent(
                    chapterId = chapterId,
                    chapterName = chapterId,
                    pages = urls.mapIndexed { idx, u -> MangaPage(idx, u) },
                )
                mangaPagesCache.put(cacheKey, res)
                return res
            }
        }
        throw IOException("获取漫画章节图片失败，请重试或在「网络工具箱」切换节点")
    }

    private suspend fun fetchMangaChapterFromWeb(
        pathWord: String,
        chapterId: String,
        t2s: Boolean,
    ): MangaChapterContent = withContext(Dispatchers.IO) {
        val html = fetchWebHtml("/comic/${encodePath(pathWord)}/chapter/${encodePath(chapterId)}")
        val cct = Regex("""var\s+cct\s*=\s*['"]([^'"]+)['"]""").find(html)?.groupValues?.getOrNull(1)
            ?: throw IOException("网页缺少章节密钥 cct")
        val contentKey = Regex("""var\s+contentKey\s*=\s*['"]([^'"]+)['"]""").find(html)?.groupValues?.getOrNull(1)
            ?: throw IOException("网页缺少章节密文 contentKey")
        val plain = CopyMangaDefaults.decryptCopyWebAes(contentKey, cct)
        val arr = CopyMangaParser.json.parseToJsonElement(plain).jsonArray
        val pages = arr.mapIndexedNotNull { idx, elem ->
            val url = (elem as? JsonObject)?.get("url")?.jsonPrimitive?.content ?: return@mapIndexedNotNull null
            MangaPage(index = idx, imageUrl = url)
        }
        val title = Regex("""<h4[^>]*>([^<]+)</h4>""").find(html)?.groupValues?.getOrNull(1)?.trim() ?: chapterId
        MangaChapterContent(
            chapterId = chapterId,
            chapterName = ChineseConverter.toSimplified(title, t2s),
            pages = pages,
        )
    }

    private suspend fun fetchWebHtml(path: String): String = withContext(Dispatchers.IO) {
        webHtmlCache.get(path)?.let { return@withContext it }

        val primary = webHost()
        val candidates = (listOf(primary) + CopyMangaDefaults.PRESET_WEB_HOSTS).distinct()
        var lastErr: Throwable? = null
        for (host in candidates) {
            try {
                val req = Request.Builder()
                    .url("https://$host$path")
                    .get()
                    .header("User-Agent", WEB_USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .build()
                clientManager.webClient.newCall(req).execute().use { resp ->
                    val html = resp.body?.string().orEmpty()
                    if (resp.isSuccessful && html.length > 500) {
                        webHtmlCache.put(path, html)
                        return@withContext html
                    }
                }
            } catch (e: Throwable) {
                lastErr = e
            }
        }
        throw lastErr ?: IOException("无法访问拷贝网页端")
    }

    override suspend fun getNovelChapterContent(
        pathWord: String,
        volumeId: String,
        rawBody: Boolean,
    ): NovelChapterContent {
        // 下载落盘按原文保存；导出与离线阅读再按当前开关决定简繁，避免下载时的开关“锁死”文本。
        val t2sTitle = if (rawBody) false else isT2S()
        val t2sBody = if (rawBody) false else isNovelT2S()
        val cacheKey = "$pathWord:$volumeId:$t2sTitle:$t2sBody"
        novelContentCache.get(cacheKey)?.let { return it }
        val loaded = fetchNovelChapterContent(pathWord, volumeId, t2sTitle, t2sBody)
        if (!loaded.isLocked && loaded.blocks.isNotEmpty()) {
            novelContentCache.put(cacheKey, loaded)
        }
        return loaded
    }

    private suspend fun fetchNovelChapterContent(
        pathWord: String,
        volumeId: String,
        t2sTitle: Boolean,
        t2sBody: Boolean,
    ): NovelChapterContent {
        val results = apiGet("/api/v3/book/${encodePath(pathWord)}/volume/${encodePath(volumeId)}")
        val raw = CopyMangaParser.parseNovelVolumeDetail(results, t2sTitle)
        if (raw.isLocked || raw.txtAddr.isBlank()) {
            if (prefs.current().enableWebViewFallback) {
                val fallbackText = webFallback.fetchRenderedText(
                    url = "https://${webHost()}/book/$pathWord/$volumeId",
                    jsExtractScript = "document.body ? document.body.innerText : ''",
                )
                if (!fallbackText.isNullOrBlank() && fallbackText.length > 80) {
                    val blocks = withContext(Dispatchers.Default) {
                        fallbackText.lines()
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .mapIndexed { idx, line ->
                                NovelBlock.Paragraph(
                                    text = ChineseConverter.toSimplified(line, t2sBody),
                                    charOffset = idx * 40,
                                )
                            }
                    }
                    return NovelChapterContent(
                        volumeId = raw.volumeId.ifBlank { volumeId },
                        volumeName = raw.volumeName,
                        prevVolumeId = raw.prevId,
                        nextVolumeId = raw.nextId,
                        blocks = blocks,
                        isLocked = false,
                    )
                }
            }
            return NovelChapterContent(
                volumeId = raw.volumeId.ifBlank { volumeId },
                volumeName = raw.volumeName,
                prevVolumeId = raw.prevId,
                nextVolumeId = raw.nextId,
                blocks = emptyList(),
                isLocked = true,
            )
        }

        val bytes = fetchContentBytes(raw.txtAddr)
        // 解码与繁简转换是纯 CPU 工作，别压在调用方主线程上（大卷正文会卡首帧）
        return withContext(Dispatchers.Default) {
            val decoded = NovelTextParser.decodeBytes(bytes, raw.txtEncoding)
            val parsed = NovelTextParser.buildVolumeContent(
                volumeId = raw.volumeId.ifBlank { volumeId },
                volumeName = raw.volumeName,
                prevVolumeId = raw.prevId,
                nextVolumeId = raw.nextId,
                rawText = decoded,
                entries = raw.entries,
                encoding = raw.txtEncoding,
            )
            if (!t2sBody) {
                parsed
            } else {
                parsed.copy(
                    blocks = parsed.blocks.map { block ->
                        when (block) {
                            is NovelBlock.Heading -> block.copy(title = ChineseConverter.toSimplified(block.title, true))
                            is NovelBlock.Paragraph -> block.copy(text = ChineseConverter.toSimplified(block.text, true))
                            is NovelBlock.Illustration -> block.copy(caption = ChineseConverter.toSimplified(block.caption, true))
                        }
                    },
                    sectionTitles = parsed.sectionTitles.map { (title, idx) ->
                        ChineseConverter.toSimplified(title, true) to idx
                    },
                )
            }
        }
    }

    override suspend fun login(
        username: String,
        password: String,
        preferWebChannel: Boolean,
    ): CopyUserProfile = withContext(Dispatchers.IO) {
        if (preferWebChannel) {
            runCatching { loginViaWeb(username, password) }
                .getOrElse { loginViaApp(username, password) }
        } else {
            runCatching { loginViaApp(username, password) }
                .getOrElse { loginViaWeb(username, password) }
        }
    }

    private suspend fun loginViaWeb(username: String, password: String): CopyUserProfile {
        val host = webHost()
        val salt = Random.nextInt(100_000, 999_999)
        val encodedPassword = Base64.encodeToString("$password-$salt".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val body = FormBody.Builder()
            .add("username", username.trim())
            .add("password", encodedPassword)
            .add("salt", salt.toString())
            .add("platform", "2")
            .add("version", "2025.12.10")
            .add("source", "freeSite")
            .build()

        val req = Request.Builder()
            .url("https://$host/api/kb/web/login")
            .post(body)
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .header("Origin", "https://$host")
            .header("Referer", "https://$host/web/login/loginByAccount?url=person%2Fhome")
            .header("platform", "2")
            .build()

        return clientManager.webClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val results = CopyMangaParser.unwrapResults(raw)
            val token = (results["token"] as? JsonPrimitive)?.content.orEmpty()
            if (token.isBlank()) throw CopyApiException(resp.code, "登录响应未包含 Token")
            CopyUserProfile(
                token = token,
                userId = (results["user_id"] as? JsonPrimitive)?.content.orEmpty(),
                username = (results["username"] as? JsonPrimitive)?.content.orEmpty().ifBlank { username.trim() },
                nickname = (results["nickname"] as? JsonPrimitive)?.content.orEmpty(),
                avatar = (results["avatar"] as? JsonPrimitive)?.content.orEmpty(),
            )
        }
    }

    private suspend fun loginViaApp(username: String, password: String): CopyUserProfile {
        val host = apiHost()
        val salt = Random.nextInt(0, 9999)
        val encodedPassword = Base64.encodeToString("$password-$salt".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val body = FormBody.Builder()
            .add("username", username.trim())
            .add("password", encodedPassword)
            .add("salt", salt.toString())
            .build()

        val req = Request.Builder()
            .url("https://$host/api/v3/login")
            .post(body)
            .build()

        return clientManager.apiClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val results = CopyMangaParser.unwrapResults(raw)
            val token = (results["token"] as? JsonPrimitive)?.content.orEmpty()
            if (token.isBlank()) throw CopyApiException(resp.code, "App 通道登录未返回 Token")
            CopyUserProfile(
                token = token,
                userId = (results["user_id"] as? JsonPrimitive)?.content.orEmpty(),
                username = (results["username"] as? JsonPrimitive)?.content.orEmpty().ifBlank { username.trim() },
                nickname = (results["nickname"] as? JsonPrimitive)?.content.orEmpty(),
                avatar = (results["avatar"] as? JsonPrimitive)?.content.orEmpty(),
            )
        }
    }

    override suspend fun verifyToken(token: String): CopyUserProfile {
        val clean = token.trim()
        val results = apiGet("/api/v3/member/info", overrideToken = clean)
        return CopyUserProfile(
            token = clean,
            userId = (results["user_id"] as? JsonPrimitive)?.content.orEmpty(),
            username = (results["username"] as? JsonPrimitive)?.content.orEmpty(),
            nickname = (results["nickname"] as? JsonPrimitive)?.content.orEmpty(),
            avatar = (results["avatar"] as? JsonPrimitive)?.content.orEmpty(),
        )
    }

    override suspend fun fetchRemoteCollections(
        type: ContentType,
        token: String,
    ): List<WorkSummary> {
        val t2s = isT2S()
        val endpoint = when (type) {
            ContentType.MANGA -> "/api/v3/member/collect/comics"
            ContentType.NOVEL -> "/api/v3/member/collect/books"
        }
        val nestedKey = if (type == ContentType.MANGA) "comic" else "book"
        val all = mutableListOf<WorkSummary>()
        var offset = 0
        val limit = 20
        while (offset < 200) {
            val results = apiGet(
                endpoint,
                mapOf(
                    "free_type" to "1",
                    "limit" to limit.toString(),
                    "offset" to offset.toString(),
                    "ordering" to "-datetime_modifier",
                ),
                overrideToken = token,
            )
            val page = CopyMangaParser.parsePagedSummaries(results, type, nestedKey, offset, limit, t2s)
            all.addAll(page.items)
            if (!page.hasMore) break
            offset += page.items.size
        }
        return all
    }

    private fun encodePath(segment: String): String =
        URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

    companion object {
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36"
    }
}
