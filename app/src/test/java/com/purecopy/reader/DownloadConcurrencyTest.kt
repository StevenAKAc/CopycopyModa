package com.purecopy.reader

import com.purecopy.reader.feature.download.DownloadConcurrency
import com.purecopy.reader.feature.download.DownloadThrottlePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 下载并发窗口：限制模式压到 2，其余按用户设定；并验证限速场景判定。 */
class DownloadConcurrencyTest {

    @Test
    fun `非限制模式按用户设定并发`() {
        assertEquals(8, DownloadConcurrency.effective(parallelism = 8, throttled = false))
        assertEquals(16, DownloadConcurrency.effective(parallelism = 16, throttled = false))
        assertEquals(4, DownloadConcurrency.effective(parallelism = 4, throttled = false))
    }

    @Test
    fun `限制模式压到两路`() {
        assertEquals(2, DownloadConcurrency.effective(parallelism = 8, throttled = true))
        assertEquals(2, DownloadConcurrency.effective(parallelism = 16, throttled = true))
    }

    @Test
    fun `用户设成一路时限制模式不会反而变多`() {
        assertEquals(1, DownloadConcurrency.effective(parallelism = 1, throttled = true))
        assertEquals(1, DownloadConcurrency.effective(parallelism = 1, throttled = false))
    }

    @Test
    fun `越界的设定会被夹回 1 到 16`() {
        assertEquals(1, DownloadConcurrency.effective(parallelism = 0, throttled = false))
        assertEquals(16, DownloadConcurrency.effective(parallelism = 99, throttled = false))
    }

    @Test
    fun `App 在后台时进入限制模式`() {
        assertTrue(DownloadThrottlePolicy.shouldThrottle(appInForeground = false, priorityRoute = false))
        assertTrue(DownloadThrottlePolicy.shouldThrottle(appInForeground = false, priorityRoute = true))
    }

    @Test
    fun `阅读与一级浏览页等优先场景进入限制模式`() {
        assertTrue(DownloadThrottlePolicy.shouldThrottle(appInForeground = true, priorityRoute = true))
    }

    @Test
    fun `其他页面包括下载管理不限制`() {
        assertFalse(DownloadThrottlePolicy.shouldThrottle(appInForeground = true, priorityRoute = false))
    }
}
