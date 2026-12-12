package com.purecopy.reader

import com.purecopy.reader.domain.model.ChapterItem
import com.purecopy.reader.feature.detail.LatestUpdate
import com.purecopy.reader.feature.detail.ResumeTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 详情页「续读落到哪一话」与「最近更新取哪个日期」。 */
class DetailResumeTest {

    private fun chapters(vararg ids: String) = ids.mapIndexed { i, id ->
        ChapterItem(id = id, name = "第${i + 1}话", index = i)
    }

    @Test
    fun `进度未就绪时不退回第一话`() {
        // 历史还没从本地库读回来：此时点按钮会从头读并覆盖进度，所以必须禁用
        assertNull(ResumeTarget.resolve(ready = false, resumeChapterId = null, chapters = chapters("c1", "c2")))
        assertNull(ResumeTarget.resolve(ready = false, resumeChapterId = "c2", chapters = chapters("c1", "c2")))
    }

    @Test
    fun `有进度时落到上次读到的一话`() {
        assertEquals(
            "c2",
            ResumeTarget.resolve(ready = true, resumeChapterId = "c2", chapters = chapters("c1", "c2", "c3")),
        )
    }

    @Test
    fun `没读过时落到第一话`() {
        assertEquals(
            "c1",
            ResumeTarget.resolve(ready = true, resumeChapterId = null, chapters = chapters("c1", "c2")),
        )
        assertEquals(
            "c1",
            ResumeTarget.resolve(ready = true, resumeChapterId = "  ", chapters = chapters("c1", "c2")),
        )
    }

    @Test
    fun `目录为空且没读过时没有可落的话`() {
        assertNull(ResumeTarget.resolve(ready = true, resumeChapterId = null, chapters = emptyList()))
    }

    @Test
    fun `最近更新优先取作品级时间`() {
        assertEquals(
            "2026-11-26",
            LatestUpdate.pick("2026-11-26", listOf("2025-04-26", "2025-12-27")),
        )
    }

    @Test
    fun `作品级时间缺失时退回目录里最新的一话`() {
        assertEquals(
            "2025-12-27",
            LatestUpdate.pick("", listOf("2025-04-26", "2025-12-27", "2025-01-01")),
        )
    }

    @Test
    fun `两处都没有有效日期时给空串`() {
        assertEquals("", LatestUpdate.pick("", listOf("", "未知")))
        assertEquals("", LatestUpdate.pick("2026-13-40", listOf("2026/00/00")))
    }

    @Test
    fun `斜杠日期能归一化后比较`() {
        assertEquals("2026-12-04", LatestUpdate.pick("2026/12/04", listOf("2026-11-26")))
        assertEquals("2026-12-04", LatestUpdate.pick("2026-11-26", listOf("2026/12/04")))
    }

    @Test
    fun `不补零的日期也能与补零日期比大小`() {
        assertEquals("2026-12-09", LatestUpdate.pick("2026-12-9", listOf("2026-12-04")))
        assertEquals("2026-12-09", LatestUpdate.pick("2026-12-04", listOf("2026-12-9")))
    }

    @Test
    fun `目录时间的显示走同一套相对时间`() {
        val list = listOf(ChapterItem(id = "c1", name = "第1话", updatedAt = "2026-12-08 10:00:00"))
        // 相对时间依赖当天日期，这里只校验日期部分能正常拼出来
        assertTrue(LatestUpdate.label("", list).startsWith("2026-12-08"))
    }
}
