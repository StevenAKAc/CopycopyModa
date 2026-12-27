package com.purecopy.reader.core.cache

import android.content.Context
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.domain.model.ChapterItem
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.WorkDetail
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 详情页「流动缓存池」。
 *
 * 解决的问题：书架里已经读过几十话的作品，每次点进去仍然当成新书，全量打网络。
 *
 * 设计：
 * - **落盘 + 内存双层**：每部作品一个 JSON 文件（`cacheDir/detail_cache/`），
 *   进程重启后仍在；内存只存解码后的副本，省掉重复解析。
 * - **占用上限**：约 1 MB 磁盘（同时受条数上限 4–40 约束，谁先撞谁生效）。
 * - **权重**：`最近进入时间 + 实际阅读时长`。单次停留不足 30 秒视为「淘书」，
 *   只更新最近进入时间、不计阅读时长，超限时这类条目优先被淘汰。
 * - 缓存放 cacheDir：系统回收空间时可能被清掉，但不影响书架与已落库的进度。
 */
@Singleton
class DetailCache internal constructor(
    limitFlow: Flow<Int>,
    private val dir: File?,
) {

    /** Hilt 入口：上限来自设置项，进程内跟随变化。 */
    @Inject
    constructor(
        @ApplicationContext context: Context,
        prefs: AppPreferencesRepository,
    ) : this(
        prefs.settings.map { it.detailCacheLimit.coerceIn(MIN_LIMIT, MAX_LIMIT) },
        File(context.cacheDir, "detail_cache"),
    )

    @Serializable
    private data class PersistedEntry(
        val detail: WorkDetail,
        val chapters: Map<String, List<ChapterItem>> = emptyMap(),
        val fetchedAt: Long = 0L,
        val lastAccessAt: Long = 0L,
        val readMillis: Long = 0L,
        /** 用户自己的续读章节；不能和 detail.lastChapterId（书源的最新一话）混用 */
        val lastReadChapterId: String? = null,
    )

    data class Entry(
        val detail: WorkDetail,
        val chaptersByGroup: Map<String, List<ChapterItem>>,
        val fetchedAt: Long,
        val lastAccessAt: Long,
        val readMillis: Long,
        val approxBytes: Long,
        /** 用户读到的章节；detail.lastChapterId 是「书源最新话」，两者语义完全不同 */
        val lastReadChapterId: String? = null,
    ) {
        /** 权重：最近访问（秒级）+ 阅读时长（分钟级封顶）。数值越大越该留下。 */
        val weight: Long
            get() = lastAccessAt / 1000L + (readMillis / 1000L).coerceAtMost(6 * 3600L) * 10L

        val isBrowsing: Boolean get() = readMillis < MIN_READ_MILLIS
    }

    data class CacheStats(
        val count: Int = 0,
        val limit: Int = DEFAULT_LIMIT,
        val approxBytes: Long = 0L,
        val diskLimitBytes: Long = MAX_DISK_BYTES,
        val titles: List<String> = emptyList(),
    )

    private val entries = LinkedHashMap<String, Entry>()

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _stats = MutableStateFlow(CacheStats(limit = DEFAULT_LIMIT))
    val stats: StateFlow<CacheStats> = _stats.asStateFlow()

    @Volatile
    private var limit: Int = DEFAULT_LIMIT

    /** clear() 递增；启动加载若在 clear 期间才完成，结果作废，避免旧缓存被重新灌回内存。 */
    private var clearGeneration: Int = 0

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        // 冷启动：把磁盘上的条目读回内存，避免每次打开都重新联网
        ioScope.launch {
            loadFromDisk()
            publish()
        }
        // 上限来自设置项，进程内跟随变化
        ioScope.launch {
            limitFlow.collect { raw ->
                val newLimit = raw.coerceIn(MIN_LIMIT, MAX_LIMIT)
                if (newLimit != limit) {
                    synchronized(entries) {
                        limit = newLimit
                        trimLocked()
                    }
                    publish()
                }
            }
        }
    }


    /**
     * 书源偶发只返回精简详情（例如镜像降级、网页兜底解析），会把「连载状态/地区/更新时间」带成空串。
     * 这里在写缓存时用旧值补空，避免一次坏响应把已知信息永久抹掉（表现为「重进详情状态就消失了」）。
     */
    private fun WorkDetail.keepKnownFields(previous: WorkDetail?): WorkDetail {
        if (previous == null) return this
        return copy(
            alias = alias.ifBlank { previous.alias },
            brief = brief.ifBlank { previous.brief },
            statusDisplay = statusDisplay.ifBlank { previous.statusDisplay },
            regionDisplay = regionDisplay.ifBlank { previous.regionDisplay },
            updatedAt = updatedAt.ifBlank { previous.updatedAt },
            lastChapterName = lastChapterName ?: previous.lastChapterName,
            lastChapterId = lastChapterId ?: previous.lastChapterId,
            authors = authors.ifEmpty { previous.authors },
            themes = themes.ifEmpty { previous.themes },
            popular = if (popular > 0) popular else previous.popular,
        )
    }

    /** 用缓存里已知的完整字段补齐一次可能不完整的网络响应，供 UI 直接使用 */
    fun enrich(key: String, detail: WorkDetail): WorkDetail =
        detail.keepKnownFields(entries[key]?.detail)

    fun keyOf(type: ContentType, pathWord: String): String = "${type.name}:$pathWord"

    @Synchronized
    fun peek(key: String): Entry? {
        val hit = entries[key] ?: return null
        val touched = hit.copy(lastAccessAt = System.currentTimeMillis())
        entries[key] = touched
        touchFile(touched, key)
        publishLocked()
        return touched
    }

    /** 详情 + 首屏目录一起写入；同一部作品重复进入时用新数据覆盖，但保留已累计的阅读时长。 */
    @Synchronized
    fun put(
        type: ContentType,
        detail: WorkDetail,
        chaptersByGroup: Map<String, List<ChapterItem>>,
    ) {
        val key = keyOf(type, detail.pathWord)
        val now = System.currentTimeMillis()
        val previous = entries[key]
        val entry = Entry(
            detail = detail.keepKnownFields(previous?.detail),
            chaptersByGroup = chaptersByGroup,
            fetchedAt = now,
            lastAccessAt = now,
            readMillis = previous?.readMillis ?: 0L,
            approxBytes = previous?.approxBytes ?: 0L,
            lastReadChapterId = previous?.lastReadChapterId,
        )
        entries[key] = entry
        trimLocked()
        persist(entry, key)
        publishLocked()
    }

    @Synchronized
    fun updateChapters(key: String, group: String, chapters: List<ChapterItem>) {
        val cur = entries[key] ?: return
        val updated = cur.copy(
            chaptersByGroup = cur.chaptersByGroup + (group to chapters),
            fetchedAt = System.currentTimeMillis(),
        )
        entries[key] = updated
        persist(updated, key)
        publishLocked()
    }

    /** 远端静默核对发现更新时调用；只改 detail，不动目录缓存。 */
    @Synchronized
    fun updateDetail(key: String, detail: WorkDetail) {
        val cur = entries[key] ?: return
        val updated = cur.copy(
            detail = detail.keepKnownFields(cur.detail),
            fetchedAt = System.currentTimeMillis(),
        )
        entries[key] = updated
        persist(updated, key)
        publishLocked()
    }

    /**
     * 静默核对成功后的写回：条目已存在就只换详情（保留目录与阅读权重），
     * 不存在时用 [fallbackChapters] 建档。
     *
     * 早先只在「远端无变化」分支写缓存，一旦吃到精简响应（状态 / 更新时间是空串），
     * 这些空洞就永远留在缓存里，之后每次进详情都要等一次网络才补得上。
     */
    @Synchronized
    fun refreshDetail(
        type: ContentType,
        detail: WorkDetail,
        fallbackChapters: Map<String, List<ChapterItem>> = emptyMap(),
    ) {
        val key = keyOf(type, detail.pathWord)
        val now = System.currentTimeMillis()
        val cur = entries[key]
        val entry = if (cur == null) {
            Entry(
                detail = detail,
                chaptersByGroup = fallbackChapters,
                fetchedAt = now,
                lastAccessAt = now,
                readMillis = 0L,
                approxBytes = 0L,
                lastReadChapterId = null,
            )
        } else {
            cur.copy(detail = detail.keepKnownFields(cur.detail), fetchedAt = now)
        }
        entries[key] = entry
        trimLocked()
        persist(entry, key)
        publishLocked()
    }

    /**
     * 累计一次阅读停留。不足 30 秒的「淘书」不计入权重，只刷新最近访问时间，
     * 避免随手翻两页的作品把真正在追的书挤出去。
     */
    @Synchronized
    fun recordReadSession(type: ContentType, pathWord: String, millis: Long) {
        val key = keyOf(type, pathWord)
        val cur = entries[key] ?: return
        val now = System.currentTimeMillis()
        val add = if (millis >= MIN_READ_MILLIS) millis else 0L
        val updated = cur.copy(lastAccessAt = now, readMillis = cur.readMillis + add)
        entries[key] = updated
        persist(updated, key)
        publishLocked()
    }

    /**
     * 阅读进度变化：记「用户读到哪」。
     * 千万不要写进 detail.lastChapterId —— 那个字段是书源返回的「最新一话」，
     * 混用后没有书架/历史的书会被当成「已读到最新话」，续读直接跳到没看过的章节。
     */
    @Synchronized
    fun updateLastReadChapter(key: String, chapterId: String) {
        val cur = entries[key] ?: return
        val updated = cur.copy(
            lastReadChapterId = chapterId,
            lastAccessAt = System.currentTimeMillis(),
        )
        entries[key] = updated
        persist(updated, key)
        publishLocked()
    }

    fun forget(type: ContentType, pathWord: String) {
        synchronized(entries) {
            val key = keyOf(type, pathWord)
            entries.remove(key)
            fileOf(key)?.delete()
            publishLocked()
        }
    }

    fun clear() {
        synchronized(entries) {
            clearGeneration++
            entries.clear()
            ioScope.launch {
                runCatching { dir?.listFiles()?.forEach { it.delete() } }
                publish()
            }
            publishLocked()
        }
    }

    fun currentLimit(): Int = limit

    // ---- 内部实现 ----

    private suspend fun loadFromDisk() {
        val directory = dir ?: return
        val generation = synchronized(entries) { clearGeneration }
        val files = withContext(Dispatchers.IO) {
            runCatching {
                val all = directory.listFiles().orEmpty()
                // 上次写入中途被杀留下的 .tmp（非 .json 不会被加载）在这里兜底清掉，避免长期堆积
                all.filter { it.isFile && it.name.endsWith(".tmp") }.forEach { tmp ->
                    runCatching { tmp.delete() }
                }
                all.filter { it.isFile && it.extension == "json" }
            }.getOrDefault(emptyList())
        }
        val loaded = LinkedHashMap<String, Entry>()
        files.forEach { file ->
            val key = decodeKey(file.nameWithoutExtension)
            runCatching {
                val saved = json.decodeFromString<PersistedEntry>(file.readText())
                loaded[key] = Entry(
                    detail = saved.detail,
                    chaptersByGroup = saved.chapters,
                    fetchedAt = saved.fetchedAt,
                    lastAccessAt = saved.lastAccessAt,
                    readMillis = saved.readMillis,
                    approxBytes = file.length(),
                    lastReadChapterId = saved.lastReadChapterId,
                )
            }
        }
        synchronized(entries) {
            // 加载期间若被 clear()（词库升级/切换繁简），丢弃这次加载结果
            if (generation != clearGeneration) return
            // 磁盘旧条目补进来；本次会话刚写入的不覆盖
            loaded.forEach { (k, v) -> entries.putIfAbsent(k, v) }
            trimLocked()
        }
    }

    private fun persist(entry: Entry, key: String) {
        val directory = dir ?: return
        ioScope.launch {
            runCatching {
                directory.mkdirs()
                val target = File(directory, fileName(key))
                val payload = PersistedEntry(
                    detail = entry.detail,
                    chapters = entry.chaptersByGroup,
                    fetchedAt = entry.fetchedAt,
                    lastAccessAt = entry.lastAccessAt,
                    readMillis = entry.readMillis,
                    lastReadChapterId = entry.lastReadChapterId,
                )
                val text = json.encodeToString(PersistedEntry.serializer(), payload)
                val tmp = File(directory, "${fileName(key)}.tmp")
                try {
                    tmp.writeText(text)
                    if (!tmp.renameTo(target)) {
                        target.writeText(text)
                    }
                } finally {
                    // 成功 rename 后 tmp 已不存在；失败/异常时清掉临时文件，不留在目录里
                    if (tmp.exists()) runCatching { tmp.delete() }
                }
                val size = target.length()
                synchronized(entries) {
                    val cur = entries[key]
                    if (cur != null && cur.approxBytes != size) entries[key] = cur.copy(approxBytes = size)
                    trimLocked()
                }
                publish()
            }
        }
    }

    /** 只刷新最近访问时间：不必重写整个文件，改一下修改时间即可。 */
    private fun touchFile(entry: Entry, key: String) {
        val file = fileOf(key) ?: return
        ioScope.launch { runCatching { if (file.exists()) file.setLastModified(entry.lastAccessAt) } }
    }

    private fun fileName(key: String): String = key.replace(':', '_') + ".json"

    /** 只还原第一个分隔符：pathWord 本身可能含下划线。 */
    private fun decodeKey(stem: String): String {
        val underscore = stem.indexOf('_')
        return if (underscore < 0) stem else stem.substring(0, underscore) + ":" + stem.substring(underscore + 1)
    }

    private fun fileOf(key: String): File? = dir?.let { File(it, fileName(key)) }

    private fun trimLocked() {
        var total = entries.values.sumOf { it.approxBytes }
        if (entries.size <= limit && total <= MAX_DISK_BYTES) return
        val victims = entries.entries
            .sortedWith(compareBy({ if (it.value.isBrowsing) 0 else 1 }, { it.value.weight }))
        for (victim in victims) {
            if (entries.size <= limit && total <= MAX_DISK_BYTES) break
            entries.remove(victim.key)
            fileOf(victim.key)?.delete()
            total -= victim.value.approxBytes
        }
    }

    private fun publish() {
        synchronized(entries) { publishLocked() }
    }

    private fun publishLocked() {
        _stats.value = CacheStats(
            count = entries.size,
            limit = limit,
            approxBytes = entries.values.sumOf { it.approxBytes },
            diskLimitBytes = MAX_DISK_BYTES,
            titles = entries.values.map { it.detail.title },
        )
    }

    companion object {
        const val DEFAULT_LIMIT = 12
        const val MIN_LIMIT = 4
        const val MAX_LIMIT = 40

        /** 单次阅读不足 30 秒不算「真读」，只算找书。 */
        const val MIN_READ_MILLIS = 30_000L

        /** 磁盘占用上限：约 1 MB，够放十几部作品的详情与目录。 */
        const val MAX_DISK_BYTES = 1L * 1024 * 1024
    }
}
