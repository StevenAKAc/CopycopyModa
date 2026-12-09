package com.purecopy.reader

import com.purecopy.reader.core.time.FriendlyTime
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** 详情页「最近更新」的相对时间。 */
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
}
