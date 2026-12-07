package com.purecopy.reader.source.copymanga

import com.purecopy.reader.core.text.ChineseConverter
import com.purecopy.reader.domain.model.ChapterGroupMeta
import com.purecopy.reader.domain.model.ChapterItem
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.FilterOptions
import com.purecopy.reader.domain.model.HomeFeed
import com.purecopy.reader.domain.model.HomeSection
import com.purecopy.reader.domain.model.MangaChapterContent
import com.purecopy.reader.domain.model.MangaPage
import com.purecopy.reader.domain.model.PagedResult
import com.purecopy.reader.domain.model.TagItem
import com.purecopy.reader.domain.model.WorkDetail
import com.purecopy.reader.domain.model.WorkSummary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

data class RawNovelVolumeDetail(
    val volumeId: String,
    val volumeName: String,
    val prevId: String?,
    val nextId: String?,
    val txtAddr: String,
    val txtEncoding: String,
    val isLocked: Boolean,
    val entries: List<RawNovelEntry>,
)

object CopyMangaParser {

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    fun unwrapResults(body: String): JsonObject {
        val root = json.parseToJsonElement(body).jsonObject
        val code = root.int("code", -1)
        if (code != 200) {
            val msg = root.str("message")
                .ifBlank { root.obj("results")?.str("detail").orEmpty() }
                .ifBlank { "接口返回错误 (code=$code)" }
            throw CopyApiException(code, msg)
        }
        return root.obj("results") ?: throw CopyApiException(code, "接口返回空 results")
    }

    fun parseMangaHome(results: JsonObject, t2s: Boolean): HomeFeed {
        val banners = results.arr("banners").mapNotNull { elem ->
            val obj = elem.asObj() ?: return@mapNotNull null
            val comic = obj.obj("comic")
            val pathWord = comic?.str("path_word").orEmpty()
            if (pathWord.isBlank()) return@mapNotNull null
            WorkSummary(
                contentType = ContentType.MANGA,
                pathWord = pathWord,
                title = cv(comic?.str("name").orEmpty().ifBlank { obj.str("brief") }, t2s),
                cover = obj.str("cover").ifBlank { comic?.str("cover").orEmpty() },
                brief = cv(obj.str("brief"), t2s),
            )
        }

        val sections = mutableListOf<HomeSection>()
        fun addSection(key: String, title: String, jsonKey: String, nestedKey: String? = null) {
            val listObj = results.obj(jsonKey)
            val arr = listObj?.arr("list") ?: results.arr(jsonKey)
            val items = arr.mapNotNull { e ->
                val itemObj = e.asObj() ?: return@mapNotNull null
                val target = if (nestedKey != null) itemObj.obj(nestedKey) ?: itemObj else itemObj
                parseComicSummary(target, t2s)
            }
            if (items.isNotEmpty()) {
                sections.add(HomeSection(key = key, title = title, items = items))
            }
        }

        addSection("manga_recs", "推荐", "recComics", nestedKey = "comic")
        addSection("manga_popular", "热门更新", "hotComics", nestedKey = "comic")
        addSection("manga_newest", "最新更新", "newComics", nestedKey = "comic")
        addSection("manga_finish", "完结佳作", "finishComics", nestedKey = "comic")
        addSection("manga_rank", "日榜精选", "rankDayComics", nestedKey = "comic")

        return HomeFeed(banners = banners, sections = sections)
    }

    fun parseComicSummary(obj: JsonObject, t2s: Boolean): WorkSummary? {
        val pathWord = obj.str("path_word")
        if (pathWord.isBlank()) return null
        val authors = obj.arr("author").mapNotNull { it.asObj()?.str("name")?.takeIf { n -> n.isNotBlank() } }
            .map { cv(it, t2s) }
        val statusObj = obj.obj("status")
        val lastObj = obj.obj("last_chapter")
        val summaryCover = obj.str("cover")
        CoverMemo.put(pathWord, summaryCover)
        return WorkSummary(
            contentType = ContentType.MANGA,
            pathWord = pathWord,
            uuid = obj.str("uuid"),
            title = cv(obj.str("name"), t2s),
            cover = summaryCover,
            brief = cv(obj.str("brief"), t2s),
            authors = authors,
            popular = obj.int("popular"),
            updatedAt = obj.str("datetime_updated"),
            lastChapterId = lastObj?.str("uuid")?.ifBlank { lastObj.str("id") }?.ifBlank { null }
                ?: obj.str("last_chapter_id").ifBlank { null },
            lastChapterName = (lastObj?.str("name")?.ifBlank { null }
                ?: obj.str("last_chapter_name").ifBlank { null })?.let { cv(it, t2s) },
            statusDisplay = cv(statusObj?.str("display").orEmpty(), t2s),
        )
    }

    fun parseNovelSummary(obj: JsonObject, t2s: Boolean): WorkSummary? {
        val pathWord = obj.str("path_word")
        if (pathWord.isBlank()) return null
        val authors = obj.arr("author").mapNotNull { it.asObj()?.str("name")?.takeIf { n -> n.isNotBlank() } }
            .map { cv(it, t2s) }
        val statusObj = obj.obj("status")
        val lastObj = obj.obj("last_chapter")
        return WorkSummary(
            contentType = ContentType.NOVEL,
            pathWord = pathWord,
            uuid = obj.str("uuid"),
            title = cv(obj.str("name"), t2s),
            cover = obj.str("cover"),
            brief = cv(obj.str("brief"), t2s),
            authors = authors,
            popular = obj.int("popular"),
            updatedAt = obj.str("datetime_updated"),
            lastChapterId = lastObj?.str("id")?.ifBlank { null }
                ?: obj.str("last_chapter_id").ifBlank { null },
            lastChapterName = (lastObj?.str("name")?.ifBlank { null }
                ?: obj.str("last_chapter_name").ifBlank { null })?.let { cv(it, t2s) },
            statusDisplay = cv(statusObj?.str("display").orEmpty(), t2s),
        )
    }

    fun parsePagedSummaries(
        results: JsonObject,
        type: ContentType,
        nestedKey: String?,
        offset: Int,
        limit: Int,
        t2s: Boolean,
    ): PagedResult<WorkSummary> {
        val items = results.arr("list").mapNotNull { elem ->
            val obj = elem.asObj() ?: return@mapNotNull null
            val target = if (nestedKey != null) obj.obj(nestedKey) ?: obj else obj
            when (type) {
                ContentType.MANGA -> parseComicSummary(target, t2s)
                ContentType.NOVEL -> parseNovelSummary(target, t2s)
            }
        }
        val total = results.int("total", items.size)
        return PagedResult(items = items, total = total, offset = offset, limit = limit)
    }

    fun parseTags(results: JsonObject, t2s: Boolean): List<TagItem> {
        return results.arr("list").mapNotNull { elem ->
            val obj = elem.asObj() ?: return@mapNotNull null
            val pathWord = obj.str("path_word")
            val name = obj.str("name")
            if (name.isBlank()) return@mapNotNull null
            TagItem(name = cv(name, t2s), pathWord = pathWord, count = obj.int("count"))
        }
    }

    fun parseMangaFilterOptions(results: JsonObject, t2s: Boolean): FilterOptions {
        val themes = results.arr("theme").mapNotNull { elem ->
            val obj = elem.asObj() ?: return@mapNotNull null
            val name = obj.str("name")
            if (name.isBlank()) return@mapNotNull null
            TagItem(name = cv(name, t2s), pathWord = obj.str("path_word"), count = obj.int("count"))
        }
        val validTops = setOf("finish", "korea", "west")
        val tops = listOf(TagItem("全部", "")) + results.arr("top").mapNotNull { elem ->
            val obj = elem.asObj() ?: return@mapNotNull null
            val pw = obj.str("path_word")
            if (pw !in validTops) return@mapNotNull null
            TagItem(name = cv(obj.str("name"), t2s), pathWord = pw)
        }
        return FilterOptions(
            themes = listOf(TagItem("全部", "")) + themes,
            regions = tops.distinctBy { it.pathWord },
        )
    }

    fun parseMangaDetail(results: JsonObject, t2s: Boolean): WorkDetail {
        val comic = results.obj("comic") ?: results
        val groupsObj = results.obj("groups")
        val groups = groupsObj?.entries?.mapNotNull { (key, v) ->
            val gObj = v.asObj() ?: return@mapNotNull null
            ChapterGroupMeta(
                pathWord = gObj.str("path_word").ifBlank { key },
                name = cv(gObj.str("name").ifBlank { key }, t2s),
                count = gObj.int("count"),
            )
        }?.takeIf { it.isNotEmpty() } ?: listOf(ChapterGroupMeta("default", "默认"))

        val lastObj = comic.obj("last_chapter")
        return WorkDetail(
            contentType = ContentType.MANGA,
            pathWord = comic.str("path_word"),
            uuid = comic.str("uuid"),
            title = cv(comic.str("name"), t2s),
            alias = cv(comic.str("alias"), t2s),
            // 详情接口偶尔不返回 cover，退回列表解析时记录的封面
            cover = comic.str("cover").ifBlank { CoverMemo.get(comic.str("path_word")) },
            brief = cv(comic.str("brief"), t2s),
            authors = comic.arr("author").mapNotNull {
                val o = it.asObj() ?: return@mapNotNull null
                TagItem(cv(o.str("name"), t2s), o.str("path_word"))
            },
            themes = comic.arr("theme").mapNotNull {
                val o = it.asObj() ?: return@mapNotNull null
                TagItem(cv(o.str("name"), t2s), o.str("path_word"))
            },
            statusDisplay = cv(comic.obj("status")?.str("display").orEmpty(), t2s),
            regionDisplay = cv(comic.obj("region")?.str("display").orEmpty(), t2s),
            popular = comic.int("popular"),
            updatedAt = comic.str("datetime_updated"),
            lastChapterId = lastObj?.str("uuid")?.ifBlank { null },
            lastChapterName = lastObj?.str("name")?.ifBlank { null }?.let { cv(it, t2s) },
            groups = groups,
            isLocked = results.bool("is_lock"),
        )
    }

    fun parseNovelDetail(results: JsonObject, t2s: Boolean): WorkDetail {
        val book = results.obj("book") ?: results
        val lastObj = book.obj("last_chapter")
        return WorkDetail(
            contentType = ContentType.NOVEL,
            pathWord = book.str("path_word"),
            uuid = book.str("uuid"),
            title = cv(book.str("name"), t2s),
            cover = book.str("cover"),
            brief = cv(book.str("brief"), t2s),
            authors = book.arr("author").mapNotNull {
                val o = it.asObj() ?: return@mapNotNull null
                TagItem(cv(o.str("name"), t2s), o.str("path_word"))
            },
            themes = book.arr("theme").mapNotNull {
                val o = it.asObj() ?: return@mapNotNull null
                TagItem(cv(o.str("name"), t2s), o.str("path_word"))
            },
            statusDisplay = cv(book.obj("status")?.str("display").orEmpty(), t2s),
            regionDisplay = cv(book.obj("region")?.str("display").orEmpty(), t2s),
            popular = book.int("popular"),
            updatedAt = book.str("datetime_updated"),
            lastChapterId = lastObj?.str("id")?.ifBlank { null },
            lastChapterName = lastObj?.str("name")?.ifBlank { null }?.let { cv(it, t2s) },
            groups = listOf(ChapterGroupMeta("volumes", "分卷目录")),
            isLocked = results.bool("is_lock"),
        )
    }

    fun parseMangaChapters(results: JsonObject, group: String, t2s: Boolean): Pair<List<ChapterItem>, Int> {
        val list = results.arr("list").mapNotNull { elem ->
            val obj = elem.asObj() ?: return@mapNotNull null
            val uuid = obj.str("uuid")
            if (uuid.isBlank()) return@mapNotNull null
            ChapterItem(
                id = uuid,
                name = cv(obj.str("name"), t2s),
                index = obj.int("index"),
                size = obj.int("size"),
                groupPathWord = group,
                prevId = obj.str("prev").ifBlank { null },
                nextId = obj.str("next").ifBlank { null },
                updatedAt = obj.str("datetime_created"),
            )
        }
        return list to results.int("total", list.size)
    }

    fun parseNovelVolumes(results: JsonObject, t2s: Boolean): List<ChapterItem> {
        return results.arr("list").mapNotNull { elem ->
            val obj = elem.asObj() ?: return@mapNotNull null
            val id = obj.str("id")
            if (id.isBlank()) return@mapNotNull null
            ChapterItem(
                id = id,
                name = cv(obj.str("name"), t2s),
                index = obj.int("index"),
                size = obj.int("count"),
                groupPathWord = "volumes",
                prevId = obj.str("prev").ifBlank { null },
                nextId = obj.str("next").ifBlank { null },
            )
        }
    }

    fun parseMangaChapterDetail(results: JsonObject, t2s: Boolean): MangaChapterContent {
        val chapter = results.obj("chapter") ?: results
        val rawUrls = chapter.arr("contents").mapNotNull { it.asObj()?.str("url")?.takeIf { u -> u.isNotBlank() } }
        val words = chapter.arr("words").mapNotNull { (it as? JsonPrimitive)?.intOrNull }

        val orderedUrls = if (words.size == rawUrls.size && words.isNotEmpty()) {
            val paired = rawUrls.indices.map { i -> words[i] to rawUrls[i] }
            paired.sortedBy { it.first }.map { it.second }
        } else {
            rawUrls
        }

        val pages = orderedUrls.mapIndexed { idx, url ->
            MangaPage(index = idx, imageUrl = url)
        }

        return MangaChapterContent(
            chapterId = chapter.str("uuid"),
            chapterName = cv(chapter.str("name"), t2s),
            prevChapterId = chapter.str("prev").ifBlank { null },
            nextChapterId = chapter.str("next").ifBlank { null },
            isLongStrip = chapter.bool("is_long"),
            pages = pages,
        )
    }

    fun parseNovelVolumeDetail(results: JsonObject, t2s: Boolean): RawNovelVolumeDetail {
        val vol = results.obj("volume") ?: results
        val entries = vol.arr("contents").mapNotNull { elem ->
            val obj = elem.asObj() ?: return@mapNotNull null
            RawNovelEntry(
                name = cv(obj.str("name"), t2s),
                contentType = obj.int("content_type"),
                contentUrl = obj.str("content").ifBlank { null },
                startLines = obj.int("start_lines", -1),
                endLines = obj.int("end_lines", -1),
            )
        }
        return RawNovelVolumeDetail(
            volumeId = vol.str("id"),
            volumeName = cv(vol.str("name"), t2s),
            prevId = vol.str("prev").ifBlank { null },
            nextId = vol.str("next").ifBlank { null },
            txtAddr = vol.str("txt_addr"),
            txtEncoding = vol.str("txt_encoding").ifBlank { "utf-8" },
            isLocked = results.bool("is_lock"),
            entries = entries,
        )
    }

    private fun cv(text: String, t2s: Boolean): String = ChineseConverter.toSimplified(text, t2s)

    private fun JsonElement.asObj(): JsonObject? = this as? JsonObject
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.arr(key: String): JsonArray = (this[key] as? JsonArray) ?: JsonArray(emptyList())
    private fun JsonObject.str(key: String): String {
        val el = this[key] ?: return ""
        if (el is JsonNull) return ""
        return (el as? JsonPrimitive)?.content ?: ""
    }

    private fun JsonObject.int(key: String, fallback: Int = 0): Int {
        val el = this[key] as? JsonPrimitive ?: return fallback
        return el.intOrNull ?: el.content.toIntOrNull() ?: fallback
    }

    private fun JsonObject.bool(key: String, fallback: Boolean = false): Boolean {
        val el = this[key] as? JsonPrimitive ?: return fallback
        return el.booleanOrNull ?: (el.content == "true" || el.content == "1")
    }
}

class CopyApiException(
    val code: Int,
    override val message: String,
) : Exception(message)
