package com.purecopy.reader

import com.purecopy.reader.core.time.TimeFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeFormatTest {

    @Test
    fun durationReadsLikeChinese() {
        assertEquals("0 分钟", TimeFormat.duration(0))
        assertEquals("< 1 分钟", TimeFormat.duration(30_000))
        assertEquals("46 分钟", TimeFormat.duration(46 * 60_000L))
        assertEquals("1 小时", TimeFormat.duration(60 * 60_000L))
        assertEquals("2 小时 13 分钟", TimeFormat.duration(133 * 60_000L))
    }

    @Test
    fun compactDurationForBadges() {
        assertEquals("0m", TimeFormat.durationCompact(0))
        assertEquals("46m", TimeFormat.durationCompact(46 * 60_000L))
        assertEquals("2h", TimeFormat.durationCompact(120 * 60_000L))
        assertEquals("2h13m", TimeFormat.durationCompact(133 * 60_000L))
    }

    @Test
    fun hoursKeepOneDecimal() {
        assertEquals("0.0", TimeFormat.hoursOneDecimal(0))
        assertEquals("1.5", TimeFormat.hoursOneDecimal(90 * 60_000L))
    }

    @Test
    fun startOfDayAndPlusDaysAreStable() {
        val base = TimeFormat.startOfDay(1_700_000_000_000)
        val next = TimeFormat.plusDays(base, 1)
        assertEquals(86_400_000L, next - base)
        assertTrue(TimeFormat.dayKey(base).length == 10)
    }

    @Test
    fun missingTimestampShowsDash() {
        assertEquals("—", TimeFormat.dateShort(null))
        assertEquals("—", TimeFormat.dateFull(0L))
    }
}
