package com.purecopy.reader

import com.purecopy.reader.feature.download.DownloadHttpException
import com.purecopy.reader.feature.download.DownloadRetryPolicy
import com.purecopy.reader.feature.download.DownloadRunGuard
import com.purecopy.reader.feature.download.DownloadScheduler
import com.purecopy.reader.feature.download.NetworkRetryBudget
import com.purecopy.reader.feature.download.withNetworkRetryGrace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

/** 网络不稳定缓冲与下载运行令牌（并发上限）回归。 */
class DownloadResilienceTest {

    @Test
    fun `瞬时网络错误可重试且缓冲区间为八秒`() {
        assertTrue(DownloadRetryPolicy.isTransient(IOException("reset")))
        assertTrue(DownloadRetryPolicy.isTransient(SocketTimeoutException("timeout")))
        assertTrue(DownloadRetryPolicy.isTransient(DownloadHttpException(503)))
        assertTrue(DownloadRetryPolicy.isTransient(DownloadHttpException(429)))
        assertTrue(DownloadRetryPolicy.isTransient(DownloadHttpException(408)))
        assertFalse(DownloadRetryPolicy.isTransient(DownloadHttpException(404)))
        assertFalse(DownloadRetryPolicy.isTransient(DownloadHttpException(403)))
        assertFalse(DownloadRetryPolicy.isTransient(IllegalStateException("bad format")))
    }

    @Test
    fun `缓冲时间内允许重试超出后停止且步长不超过剩余预算`() {
        val budget = NetworkRetryBudget()
        assertTrue(budget.canRetry())
        assertEquals(400L, budget.nextWaitMs())
        budget.consume(7_500L)
        assertTrue(budget.canRetry())
        assertEquals(400L, budget.nextWaitMs())
        budget.consume(300L)
        assertEquals(200L, budget.nextWaitMs())
        budget.consume(200L)
        assertFalse(budget.canRetry())
        assertEquals(1L, budget.nextWaitMs())
    }

    @Test
    fun `同一操作的多次重试共享八秒预算不会重置`() {
        val budget = NetworkRetryBudget()
        repeat(19) {
            assertTrue(budget.canRetry())
            budget.consume(budget.nextWaitMs())
        }
        assertEquals(7_600L, budget.waitedMs)
        assertTrue(budget.canRetry())
        val last = budget.nextWaitMs()
        assertEquals(400L, last)
        budget.consume(last)
        assertEquals(8_000L, budget.waitedMs)
        assertFalse(budget.canRetry())
    }

    @Test
    fun `只有当前 RUNNING 且令牌匹配的任务才允许执行与写回`() {
        assertTrue(
            DownloadRunGuard.canRun(
                DownloadScheduler.STATUS_DOWNLOADING,
                "token-A",
                "token-A",
            )
        )
        // 已被调度器替换/回收、失败或暂停的旧任务：即便 WorkManager 恢复，也必须直接退出
        assertFalse(
            DownloadRunGuard.canRun(
                DownloadScheduler.STATUS_FAILED,
                "token-A",
                "token-A",
            )
        )
        assertFalse(
            DownloadRunGuard.canRun(
                DownloadScheduler.STATUS_QUEUED,
                "",
                "token-A",
            )
        )
        assertFalse(
            DownloadRunGuard.canRun(
                DownloadScheduler.STATUS_DOWNLOADING,
                "token-B",
                "token-A",
            )
        )
        assertFalse(
            DownloadRunGuard.canRun(
                DownloadScheduler.STATUS_PAUSED,
                "token-A",
                "token-A",
            )
        )
    }

    @Test
    fun `瞬时错误在缓冲期内重试并在恢复后成功`() = runBlocking {
        var attempts = 0
        val waits = mutableListOf<Long>()
        var online = false
        val result = withNetworkRetryGrace(
            isNetworkAvailable = { online },
            sleeper = {
                waits += it
                online = true
            },
            block = {
                attempts++
                if (attempts < 3) throw IOException("flaky")
                "ok"
            },
        )
        assertEquals("ok", result)
        assertEquals(3, attempts)
        assertEquals(listOf(400L, 400L), waits)
    }

    @Test
    fun `持续离线时等待探测网络直到八秒缓冲用尽`() = runBlocking {
        var attempts = 0
        val waits = mutableListOf<Long>()
        val err = assertThrows(IOException::class.java) {
            runBlocking {
                withNetworkRetryGrace(
                    isNetworkAvailable = { false },
                    sleeper = { waits += it },
                    block = {
                        attempts++
                        throw IOException("offline")
                    },
                )
            }
        }
        assertEquals("offline", err.message)
        // 离线时在缓冲期内持续探测网络（20 次 × 400ms），未恢复才抛出
        assertEquals(1, attempts)
        assertEquals(20, waits.size)
        assertEquals(8_000L, waits.sum())
    }

    @Test
    fun `在线但请求持续失败时同样按八秒预算截止`() = runBlocking {
        var attempts = 0
        val waits = mutableListOf<Long>()
        assertThrows(IOException::class.java) {
            runBlocking {
                withNetworkRetryGrace(
                    isNetworkAvailable = { true },
                    sleeper = { waits += it },
                    block = {
                        attempts++
                        throw IOException("server error")
                    },
                )
            }
        }
        assertEquals(20, attempts)
        assertEquals(8_000L, waits.sum())
    }

    @Test
    fun `非瞬时错误不做等待直接失败`() = runBlocking {
        var attempts = 0
        val waits = mutableListOf<Long>()
        assertThrows(DownloadHttpException::class.java) {
            runBlocking {
                withNetworkRetryGrace(
                    isNetworkAvailable = { true },
                    sleeper = { waits += it },
                    block = {
                        attempts++
                        throw DownloadHttpException(404)
                    },
                )
            }
        }
        assertEquals(1, attempts)
        assertTrue(waits.isEmpty())
    }
}
