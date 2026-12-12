package com.purecopy.reader

import com.purecopy.reader.core.time.FriendlyTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** 详情页「最近更新」的相对时间与日期归一化。 */
class FriendlyTimeTest {

    private val today = LocalDate.of(2026, 12, 8)

    @Test
    fun relativeDays() {
        assertEquals("今天", FriendlyTime.relative("2026-12-08 10:00:00", today))
        assertEquals("昨天", FriendlyTime.relative("2026-12-07 23:59:00", today))
        assertEquals("3 天前", FriendlyTime.relative("2026-12-05 08:00:00", today))
        assertEquals("", FriendlyTime.relative("2026-09-01 08:00:00", today))
    }

    @Test
    fun labelFallsBackToDate() {
        assertEquals("2026-12-05（3 天前）", FriendlyTime.updatedLabel("2026-12-05 08:00:00", today))
        assertEquals("2026-09-01", FriendlyTime.updatedLabel("2026-09-01 08:00:00", today))
        assertEquals("", FriendlyTime.updatedLabel("", today))
    }

    @Test
    fun `不同通道的日期写法都能归一化`() {
        listOf(
            "2026-12-04",
            "2026-12-04 00:00:00",
            "2026-12-04T00:00:00+08:00",
            "2026/12/04",
            "2026.12.04",
            "2026年12月4日",
            "2026-12-4",
            "20261204",
            "  2026-12-04  ",
        ).forEach { raw ->
            assertEquals("归一化失败：$raw", "2026-12-04", FriendlyTime.normalize(raw))
        }
    }

    @Test
    fun `时间戳能还原成日期`() {
        val millis = LocalDate.of(2026, 12, 4).atTime(12, 0)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals("2026-12-04", FriendlyTime.normalize(millis.toString()))
        assertEquals("2026-12-04", FriendlyTime.normalize((millis / 1000).toString()))
    }

    @Test
    fun `无效输入返回空串而不是乱解析`() {
        listOf("", "未知", "2026-13-40", "2026-00-10", "abc", "0", "12345678901234").forEach { raw ->
            assertEquals("不该被当成日期：$raw", "", FriendlyTime.normalize(raw))
            assertFalse(FriendlyTime.isUsableDate(raw))
        }
        assertTrue(FriendlyTime.isUsableDate("2026-12-04"))
    }
}
