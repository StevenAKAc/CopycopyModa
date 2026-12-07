package com.purecopy.reader

import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.feature.download.EpubDocument
import com.purecopy.reader.feature.download.EpubTocBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 目录层级要求（issue 反馈）：轻小说目录必须包含「卷 -> 章」两级；漫画只列到章。
 */
class EpubTocBuilderTest {

    private fun novelDoc(chapter: String, volume: String) = EpubDocument(
        fileName = "chapter_${chapter.hashCode()}.xhtml",
        title = chapter,
        chapterTitle = chapter,
        volumeTitle = volume,
    )

    @Test
    fun novelTocNestsChaptersUnderVolumes() {
        val docs = listOf(
            novelDoc("第1章", "第一卷"),
            novelDoc("第2章", "第一卷"),
            novelDoc("第3章", "第二卷"),
        )
        val toc = EpubTocBuilder.build("作品", docs, ContentType.NOVEL)

        // 导航目录里应出现两个卷标题与三条章节链接
        assertEquals(2, Regex("<span>第.卷</span>").findAll(toc.nav).count())
        assertEquals(3, Regex("<a href=\"pages/chapter_").findAll(toc.nav).count())
        // 卷内嵌套：<li><span>..</span><ol>..</ol></li>
        assertTrue(toc.nav.contains("<span>第一卷</span>"))
        assertTrue(toc.nav.contains("<ol>"))

        // NCX 里卷 + 章 = 5 个 navPoint，且层级深度为 2
        assertEquals(5, Regex("<navPoint ").findAll(toc.ncx).count())
        assertTrue(toc.ncx.contains("dtb:depth\" content=\"2\""))
    }

    @Test
    fun novelWithoutVolumeInfoFallsBackToFlatToc() {
        val docs = listOf(novelDoc("第1章", ""), novelDoc("第2章", ""))
        val toc = EpubTocBuilder.build("作品", docs, ContentType.NOVEL)
        assertEquals(0, Regex("<span>").findAll(toc.nav).count())
        assertEquals(2, Regex("<a href=\"pages/").findAll(toc.nav).count())
        assertEquals(2, Regex("<navPoint ").findAll(toc.ncx).count())
    }

    @Test
    fun eachVolumeKeepsSingleIllustrationEntry() {
        val docs = listOf(
            novelDoc("第一卷 序", "第一卷"),
            novelDoc("第一卷 插图", "第一卷"),
            novelDoc("第一卷 插圖 2", "第一卷"),
            novelDoc("第一卷 ～第一败～", "第一卷"),
            novelDoc("第一卷 彩页", "第一卷"),
        )
        val toc = EpubTocBuilder.build("作品", docs, ContentType.NOVEL)
        // 五个章节里，三条插图只保留一条，且不标号
        assertEquals(1, Regex("<a href=\"pages/[^\"]+\">插图</a>").findAll(toc.nav).count())
        assertEquals(3, Regex("<a href=\"pages/").findAll(toc.nav).count())
        assertTrue(!toc.nav.contains("插圖 2"))
        assertTrue(!toc.nav.contains("彩页"))
    }

    @Test
    fun novelWithoutVolumesStillCollapsesIllustrations() {
        val docs = listOf(
            novelDoc("第一章", ""),
            novelDoc("插图", ""),
            novelDoc("插图 2", ""),
            novelDoc("第二章", ""),
        )
        val toc = EpubTocBuilder.build("作品", docs, ContentType.NOVEL)
        // 平铺目录下插图也只保留一条，且不标号
        assertEquals(3, Regex("<a href=\"pages/").findAll(toc.nav).count())
        assertEquals(1, Regex("<a href=\"pages/[^\"]+\">插图</a>").findAll(toc.nav).count())
        assertTrue(!toc.nav.contains("插图 2"))
    }

    @Test
    fun mangaTocListsChaptersNotEveryPage() {
        val docs = (1..5).map { page ->
            EpubDocument(
                fileName = "page_0000$page.xhtml",
                title = "第01话 · 第${page}页",
                chapterTitle = "第01话",
            )
        } + (1..3).map { page ->
            EpubDocument(
                fileName = "page_1000$page.xhtml",
                title = "第02话 · 第${page}页",
                chapterTitle = "第02话",
            )
        }
        val toc = EpubTocBuilder.build("作品", docs, ContentType.MANGA)
        // 8 页只应产生 2 条目录项
        assertEquals(2, Regex("<a href=\"pages/").findAll(toc.nav).count())
        assertEquals(2, Regex("<navPoint ").findAll(toc.ncx).count())
        assertTrue(toc.nav.contains("pages/page_00001.xhtml"))
    }
}
