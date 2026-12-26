package com.purecopy.reader

import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.NovelBlock
import com.purecopy.reader.domain.model.NovelChapterContent
import com.purecopy.reader.feature.download.ExportFormat
import com.purecopy.reader.feature.download.NovelExportText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** v1.6.4：导出默认格式与小说导出的简繁处理。 */
class ExportAndNovelTextTest {

    @Test
    fun `漫画和轻小说的默认导出格式都是 EPUB`() {
        assertEquals(ExportFormat.EPUB, ExportFormat.defaultFor(ContentType.MANGA))
        assertEquals(ExportFormat.EPUB, ExportFormat.defaultFor(ContentType.NOVEL))
    }

    @Test
    fun `开启简繁转换时小说导出转成简体`() {
        val content = NovelChapterContent(
            volumeId = "v1",
            volumeName = "第一卷 風起",
            blocks = listOf(
                NovelBlock.Heading("第一章 龍之夢", 0),
                NovelBlock.Paragraph("這是一個關於時間與記憶的故事。", 0),
            ),
            sectionTitles = listOf("第一章 龍之夢" to 0),
        )
        val converted = NovelExportText.prepare(content, convertT2S = true)
        assertEquals("第一卷 风起", converted.volumeName)
        assertEquals("第一章 龙之梦", (converted.blocks[0] as NovelBlock.Heading).title)
        assertEquals("这是一个关于时间与记忆的故事。", (converted.blocks[1] as NovelBlock.Paragraph).text)
        assertEquals("第一章 龙之梦", converted.sectionTitles.first().first)
    }

    @Test
    fun `关闭简繁转换时小说导出保持原文`() {
        val heading = NovelBlock.Heading("第一章 龍之夢", 0)
        val content = NovelChapterContent(
            volumeId = "v1",
            volumeName = "第一卷 風起",
            blocks = listOf(heading),
            sectionTitles = listOf("第一章 龍之夢" to 0),
        )
        val kept = NovelExportText.prepare(content, convertT2S = false)
        assertSame(content, kept)
        assertEquals("第一章 龍之夢", (kept.blocks[0] as NovelBlock.Heading).title)
    }
}
