package com.purecopy.reader

import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.feature.download.ChapterNaming
import com.purecopy.reader.feature.download.ExportPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 导出分包规则（issue 反馈）：
 * - 漫画按话导出：每 6 话一个文件，文件名「作品名 第002话-第007话」（三位补零）；
 *   超过三位时按实际位数补零，不截断。
 * - 下载的就是卷：一卷一个文件，卷号最多两位、不补零。
 * - 话卷混合：各按各自规则。
 * - 轻小说：合并为单本。
 */
class ExportPlannerTest {

    private fun task(name: String, index: Int = 0) = DownloadTaskEntity(
        taskId = "t$index",
        contentType = "MANGA",
        pathWord = "work",
        workTitle = "作品",
        cover = "",
        chapterId = "c$index",
        chapterName = name,
        status = "COMPLETED",
        createdAt = index.toLong(),
    )

    @Test
    fun chapterLabelsUseThreeDigitsAndScaleBeyondThat() {
        assertEquals("第002话", ExportPlanner.chapterRangeLabel(listOf(2)))
        assertEquals("第002话-第007话", ExportPlanner.chapterRangeLabel(listOf(2, 7)))
        // 超过三位不截断，按实际位数补零
        assertEquals("第1000话-第1006话", ExportPlanner.chapterRangeLabel(listOf(1000, 1006)))
        assertEquals("第0998话-第1004话", ExportPlanner.chapterRangeLabel(listOf(998, 1004)))
    }

    @Test
    fun mangaChaptersAreGroupedSixPerFile() {
        val tasks = (1..14).map { task("第${it}话", it) }
        val plans = ExportPlanner.plan("作品", ContentType.MANGA, tasks)
        assertEquals(3, plans.size)
        assertEquals("作品 第001话-第006话", plans[0].fileName)
        assertEquals("作品 第007话-第012话", plans[1].fileName)
        assertEquals("作品 第013话-第014话", plans[2].fileName)
        assertEquals(listOf(6, 6, 2), plans.map { it.tasks.size })
    }

    @Test
    fun volumesExportOneFileEachWithoutPadding() {
        val tasks = (1..3).map { task("单行本 第${it}卷", it) }
        val plans = ExportPlanner.plan("作品", ContentType.MANGA, tasks)
        assertEquals(3, plans.size)
        assertEquals(listOf("作品 第1卷", "作品 第2卷", "作品 第3卷"), plans.map { it.fileName })
    }

    @Test
    fun mixedVolumesAndChaptersFollowTheirOwnRules() {
        val tasks = listOf(
            task("第1卷", 1),
            task("第2卷", 2),
            task("第1话", 3),
            task("第2话", 4),
            task("第3话", 5),
            task("第4话", 6),
            task("第5话", 7),
            task("第6话", 8),
            task("第7话", 9),
        )
        val plans = ExportPlanner.plan("作品", ContentType.MANGA, tasks)
        val names = plans.map { it.fileName }
        assertTrue(names.contains("作品 第1卷"))
        assertTrue(names.contains("作品 第2卷"))
        assertTrue(names.contains("作品 第001话-第006话"))
        assertTrue(names.contains("作品 第007话"))
    }

    @Test
    fun unnamedChaptersDoNotPolluteFileNames() {
        val tasks = listOf(
            task("第1话", 1), task("第2话", 2), task("第3话", 3),
            task("兔女郎特典", 4), task("第4话", 5),
        )
        val plans = ExportPlanner.plan("作品", ContentType.MANGA, tasks)
        assertEquals(1, plans.size)
        // 有编号时按编号区间命名，无编号的特典不参与命名
        assertEquals("作品 第001话-第004话", plans[0].fileName)
    }

    @Test
    fun customChaptersPerFileIsHonoured() {
        val tasks = (1..7).map { task("第${it}话", it) }
        val plans = ExportPlanner.plan("作品", ContentType.MANGA, tasks, chaptersPerFile = 3)
        assertEquals(listOf(3, 3, 1), plans.map { it.tasks.size })
        assertEquals("作品 第001话-第003话", plans[0].fileName)
        assertEquals("作品 第007话", plans[2].fileName)
    }

    @Test
    fun novelStaysSingleFile() {
        val tasks = (1..20).map { task("第${it}章", it) }
        val plans = ExportPlanner.plan("作品", ContentType.NOVEL, tasks)
        assertEquals(1, plans.size)
        assertEquals("作品", plans[0].fileName)
        assertEquals(20, plans[0].tasks.size)
    }

    @Test
    fun chapterNamingHandlesVariantSpellings() {
        assertEquals(3, ChapterNaming.chapterOf("第3話 相遇"))
        assertEquals(12, ChapterNaming.chapterOf("第12话"))
        assertEquals(2, ChapterNaming.volumeOf("单行本 第2卷"))
        assertTrue(ChapterNaming.isVolume("第1卷 第3话"))
        assertEquals(null, ChapterNaming.chapterOf("番外篇"))
    }
}
