package com.purecopy.reader

import com.purecopy.reader.domain.model.NovelBlock
import com.purecopy.reader.feature.download.NovelSectionSplitter
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 轻小说目录要求「卷 -> 章」：下载单元是一卷，卷内章节来自正文的 Heading 块。
 */
class NovelSectionSplitterTest {

    private fun heading(t: String) = NovelBlock.Heading(t, 0)
    private fun para(t: String) = NovelBlock.Paragraph(t, 0)

    @Test
    fun splitsVolumeIntoChaptersByHeadings() {
        val blocks = listOf(
            heading("第一卷 序"),
            para("正文1"),
            heading("第一卷 ～第一败～专业青梅竹马"),
            para("正文2"),
            para("正文2续"),
            heading("第一卷 Intermission 乖宝宝"),
            para("正文3"),
        )
        val sections = NovelSectionSplitter.split(blocks, "第一卷")
        assertEquals(3, sections.size)
        assertEquals(listOf("序", "～第一败～专业青梅竹马", "Intermission 乖宝宝"), sections.map { it.title })
        assertEquals(1, sections[0].blocks.size)
        assertEquals(2, sections[1].blocks.size)
    }

    @Test
    fun frontMatterBeforeFirstHeadingKeepsVolumeAsTitle() {
        val blocks = listOf(
            para("台版 转自 轻之国度"),
            heading("第一卷 序"),
            para("正文"),
        )
        val sections = NovelSectionSplitter.split(blocks, "第一卷")
        assertEquals(2, sections.size)
        assertEquals("卷首", sections[0].title)
        // 卷名不在标题开头时原样保留
        assertEquals("序", sections[1].title)
    }

    @Test
    fun headingWithoutVolumePrefixIsKeptAsIs() {
        assertEquals("第3章 相遇", NovelSectionSplitter.stripVolumePrefix("第3章 相遇", "第一卷"))
        assertEquals("序", NovelSectionSplitter.stripVolumePrefix("第一卷 序", "第一卷"))
        // 没有卷信息时不该擅自去掉前缀
        assertEquals("第一卷 序", NovelSectionSplitter.stripVolumePrefix("第一卷 序", ""))
    }
}
