package com.purecopy.reader

import com.purecopy.reader.core.cache.DetailCache
import com.purecopy.reader.domain.model.ChapterItem
import com.purecopy.reader.domain.model.ChapterGroupMeta
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.WorkDetail
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailCacheTest {

    private fun cache(limit: Int = DetailCache.DEFAULT_LIMIT): DetailCache {
        // dir = null：单测不落盘，只验证池子的权重与淘汰逻辑
        return DetailCache(emptyFlow(), null)
    }

    private fun detail(pathWord: String, title: String, lastChapterId: String? = "c1") = WorkDetail(
        contentType = ContentType.MANGA,
        pathWord = pathWord,
        title = title,
        cover = "",
        brief = "简介",
        groups = listOf(ChapterGroupMeta("default", "默认")),
        lastChapterId = lastChapterId,
    )

    private fun chapters(count: Int = 3) = listOf("default" to (1..count).map {
        ChapterItem(id = "c$it", name = "第${it}话", index = it)
    })

    @Test
    fun `写入后可命中并带回目录`() {
        val c = cache()
        c.put(ContentType.MANGA, detail("a", "作品A"), chapters(2).toMap())

        val hit = c.peek(c.keyOf(ContentType.MANGA, "a"))
        assertNotNull(hit)
        assertEquals("作品A", hit!!.detail.title)
        assertEquals(2, hit.chaptersByGroup["default"]?.size)
        assertEquals(1, c.stats.value.count)
    }

    @Test
    fun `未写入的作品不会伪造命中`() {
        val c = cache()
        assertNull(c.peek(c.keyOf(ContentType.NOVEL, "missing")))
    }

    @Test
    fun `超过上限时按权重淘汰，真读过的优先留下`() {
        val c = cache()
        // 先塞满上限
        repeat(DetailCache.DEFAULT_LIMIT) { i ->
            c.put(ContentType.MANGA, detail("w$i", "作品$i"), chapters(1).toMap())
        }
        assertEquals(DetailCache.DEFAULT_LIMIT, c.stats.value.count)

        // 让第一部的阅读时长远超其它（> 30 秒才计入权重）
        c.recordReadSession(ContentType.MANGA, "w0", 120_000L)
        // 再塞一部，必然触发淘汰
        c.put(ContentType.MANGA, detail("new", "新作品"), chapters(1).toMap())

        assertEquals(DetailCache.DEFAULT_LIMIT, c.stats.value.count)
        assertNotNull("读过 2 分钟的作品不该被淘汰", c.peek(c.keyOf(ContentType.MANGA, "w0")))
        assertNotNull(c.peek(c.keyOf(ContentType.MANGA, "new")))
    }

    @Test
    fun `不足30秒的停留不计入阅读权重`() {
        val c = cache()
        c.put(ContentType.MANGA, detail("a", "作品A"), chapters(1).toMap())
        c.recordReadSession(ContentType.MANGA, "a", 10_000L)

        val hit = c.peek(c.keyOf(ContentType.MANGA, "a"))!!
        assertEquals(0L, hit.readMillis)
        assertTrue("淘书条目应标记为可优先淘汰", hit.isBrowsing)
    }

    @Test
    fun `满30秒才计入阅读时长`() {
        val c = cache()
        c.put(ContentType.MANGA, detail("a", "作品A"), chapters(1).toMap())
        c.recordReadSession(ContentType.MANGA, "a", 45_000L)

        val hit = c.peek(c.keyOf(ContentType.MANGA, "a"))!!
        assertEquals(45_000L, hit.readMillis)
        assertTrue(!hit.isBrowsing)
    }

    @Test
    fun `退出阅读只更新用户的续读章节，不改书源的最新一话`() {
        val c = cache()
        c.put(ContentType.MANGA, detail("a", "作品A", lastChapterId = "c1"), chapters(3).toMap())
        c.updateLastReadChapter(c.keyOf(ContentType.MANGA, "a"), "c3")

        val hit = c.peek(c.keyOf(ContentType.MANGA, "a"))!!
        assertEquals("c3", hit.lastReadChapterId)
        // detail.lastChapterId 是「书源最新一话」，被续读覆盖会让没读过的书直接跳到最新话
        assertEquals("c1", hit.detail.lastChapterId)
    }

    @Test
    fun `重新进入同一作品时保留已累计的阅读时长`() {
        val c = cache()
        c.put(ContentType.MANGA, detail("a", "作品A"), chapters(1).toMap())
        c.recordReadSession(ContentType.MANGA, "a", 60_000L)
        // 再次进入详情会重新 put，标题/目录刷新但不该把阅读时长清零
        c.put(ContentType.MANGA, detail("a", "作品A（改名）"), chapters(2).toMap())

        val hit = c.peek(c.keyOf(ContentType.MANGA, "a"))!!
        assertEquals("作品A（改名）", hit.detail.title)
        assertEquals(60_000L, hit.readMillis)
        assertEquals(2, hit.chaptersByGroup["default"]?.size)
    }

    @Test
    fun `一键清除后池子为空`() {
        val c = cache()
        c.put(ContentType.MANGA, detail("a", "作品A"), chapters(1).toMap())
        c.clear()

        assertEquals(0, c.stats.value.count)
        assertEquals(0L, c.stats.value.approxBytes)
        assertNull(c.peek(c.keyOf(ContentType.MANGA, "a")))
    }

    @Test
    fun `漫画与轻小说共池，但键不冲突`() {
        val c = cache()
        c.put(ContentType.MANGA, detail("same", "漫画版"), chapters(1).toMap())
        c.put(
            ContentType.NOVEL,
            WorkDetail(
                contentType = ContentType.NOVEL,
                pathWord = "same",
                title = "小说版",
                cover = "",
                groups = listOf(ChapterGroupMeta("default", "默认")),
            ),
            chapters(1).toMap(),
        )

        assertEquals(2, c.stats.value.count)
        assertEquals("漫画版", c.peek(c.keyOf(ContentType.MANGA, "same"))!!.detail.title)
        assertEquals("小说版", c.peek(c.keyOf(ContentType.NOVEL, "same"))!!.detail.title)
    }

    @Test
    fun `网络回精简详情时不应抹掉已知的状态与更新时间`() {
        val c = cache()
        c.put(
            ContentType.MANGA,
            detail("a", "作品A", lastChapterId = "c1").copy(
                statusDisplay = "连载中",
                regionDisplay = "日本",
                updatedAt = "2026-12-08 10:00:00",
            ),
            chapters(1).toMap(),
        )
        // 兜底解析回来的详情：状态/地区/更新时间全空
        c.updateDetail(c.keyOf(ContentType.MANGA, "a"), detail("a", "作品A"))

        val hit = c.peek(c.keyOf(ContentType.MANGA, "a"))!!
        assertEquals("连载中", hit.detail.statusDisplay)
        assertEquals("日本", hit.detail.regionDisplay)
        assertEquals("2026-12-08 10:00:00", hit.detail.updatedAt)
    }
}
