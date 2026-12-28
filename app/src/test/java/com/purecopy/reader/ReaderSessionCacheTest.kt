package com.purecopy.reader

import com.purecopy.reader.core.cache.ReaderSessionCache
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.MangaChapterContent
import com.purecopy.reader.domain.model.MangaPage
import com.purecopy.reader.domain.model.NovelBlock
import com.purecopy.reader.domain.model.NovelChapterContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** 阅读器 3 话滚动缓存池：LRU、页面目录清理、换作品/冷启动清理规则。 */
class ReaderSessionCacheTest {

    private val root = Files.createTempDirectory("reader-cache-test").toFile()
    private val cache = ReaderSessionCache(root)

    private fun manga(chapterId: String) = MangaChapterContent(
        chapterId = chapterId,
        chapterName = chapterId,
        pages = listOf(MangaPage(0, "https://example.invalid/$chapterId/0.jpg")),
    )

    private fun novel(volumeId: String) = NovelChapterContent(
        volumeId = volumeId,
        volumeName = volumeId,
        blocks = listOf(NovelBlock.Paragraph(text = "正文", charOffset = 0)),
    )

    @Test
    fun `漫画只保留最近访问的3话并删除被淘汰章节的页面文件`() {
        assertTrue(cache.beginWork(ContentType.MANGA, "workA"))
        cache.putManga("workA", "c1", manga("c1"))
        cache.putManga("workA", "c2", manga("c2"))
        cache.putManga("workA", "c3", manga("c3"))
        val page1 = cache.pageFile(ContentType.MANGA, "workA", "c1", "0")
        assertNotNull(page1)
        page1!!.writeText("img1")
        val page2 = cache.pageFile(ContentType.MANGA, "workA", "c2", "0")
        assertNotNull(page2)
        page2!!.writeText("img2")
        assertNotNull(cache.cachedPageFile(ContentType.MANGA, "workA", "c1", "0"))

        // 访问 c1 后其变为最新，再放入 c4 应淘汰 c2（连同 c2 的页面文件）
        assertNotNull(cache.getManga("workA", "c1"))
        cache.putManga("workA", "c4", manga("c4"))
        assertEquals(3, listOf("c1", "c2", "c3", "c4").count { cache.getManga("workA", it) != null })
        assertNotNull(cache.getManga("workA", "c1"))
        assertNull(cache.getManga("workA", "c2"))
        assertTrue(page1.exists())
        assertFalse(page2.exists())
        assertTrue(cache.isChapterActive(ContentType.MANGA, "workA", "c1"))
        assertFalse(cache.isChapterActive(ContentType.MANGA, "workA", "c2"))
    }

    @Test
    fun `打开同类型另一部作品清空该类型但保留另一类型缓存`() {
        cache.beginWork(ContentType.MANGA, "workA")
        cache.putManga("workA", "c1", manga("c1"))
        val page = cache.pageFile(ContentType.MANGA, "workA", "c1", "0")!!
        page.writeText("img")
        cache.beginWork(ContentType.NOVEL, "novelA")
        cache.putNovel("novelA", "v1", novel("v1"))

        // 漫画换到另一部作品：漫画清空、小说不受影响
        assertTrue(cache.beginWork(ContentType.MANGA, "workB"))
        assertNull(cache.getManga("workA", "c1"))
        assertFalse(page.exists())
        assertNotNull(cache.getNovel("novelA", "v1"))

        // 同一作品内切换章节不清空
        assertFalse(cache.beginWork(ContentType.MANGA, "workB"))
    }

    @Test
    fun `小说独立保留最近3卷`() {
        cache.beginWork(ContentType.NOVEL, "novelA")
        cache.putNovel("novelA", "v1", novel("v1"))
        cache.putNovel("novelA", "v2", novel("v2"))
        cache.putNovel("novelA", "v3", novel("v3"))
        assertNotNull(cache.getNovel("novelA", "v1"))
        cache.putNovel("novelA", "v4", novel("v4"))
        assertNotNull(cache.getNovel("novelA", "v1"))
        assertNull(cache.getNovel("novelA", "v2"))
        assertNotNull(cache.getNovel("novelA", "v3"))
        assertNotNull(cache.getNovel("novelA", "v4"))
    }

    @Test
    fun `冷启动清理会清空内存与页面图片目录`() {
        cache.beginWork(ContentType.MANGA, "workA")
        cache.putManga("workA", "c1", manga("c1"))
        val page = cache.pageFile(ContentType.MANGA, "workA", "c1", "0")!!
        page.writeText("img")
        cache.clearAll()
        assertNull(cache.getManga("workA", "c1"))
        assertFalse(root.exists())
    }
}
