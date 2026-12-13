package com.purecopy.reader

import com.purecopy.reader.feature.download.DownloadConcurrency
import org.junit.Assert.assertEquals
import org.junit.Test

/** 下载并发窗口：前台压到 2，后台按用户设定；两者都不越界。 */
class DownloadConcurrencyTest {

    @Test
    fun `后台按用户设定并发`() {
        assertEquals(8, DownloadConcurrency.effective(parallelism = 8, foreground = false))
        assertEquals(16, DownloadConcurrency.effective(parallelism = 16, foreground = false))
        assertEquals(4, DownloadConcurrency.effective(parallelism = 4, foreground = false))
    }

    @Test
    fun `前台压到两路`() {
        assertEquals(2, DownloadConcurrency.effective(parallelism = 8, foreground = true))
        assertEquals(2, DownloadConcurrency.effective(parallelism = 16, foreground = true))
    }

    @Test
    fun `用户设成一路时前台不会反而变多`() {
        assertEquals(1, DownloadConcurrency.effective(parallelism = 1, foreground = true))
        assertEquals(1, DownloadConcurrency.effective(parallelism = 1, foreground = false))
    }

    @Test
    fun `越界的设定会被夹回 1 到 16`() {
        assertEquals(1, DownloadConcurrency.effective(parallelism = 0, foreground = false))
        assertEquals(16, DownloadConcurrency.effective(parallelism = 99, foreground = false))
    }
}
