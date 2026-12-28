package com.purecopy.reader.feature.download

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException

/** 下载图片/接口返回非 2xx 时抛出；仅 408/429/5xx 视为可重试的瞬时错误。 */
internal class DownloadHttpException(val code: Int) : Exception("HTTP $code")

/**
 * 网络不稳定时的重试缓冲策略（纯函数，便于单测）。
 *
 * 目标：当前章节遇到瞬时网络错误时先原地等待网络恢复并重试，最多 [GRACE_MS] 毫秒；
 * 缓冲期内恢复则继续当前章节，超出缓冲期才向上抛错、由队列顺延下一话。
 */
internal object DownloadRetryPolicy {
    /** 缓冲时间：5~10 秒区间取 8 秒。 */
    const val GRACE_MS = 8_000L
    /** 轮询网络是否恢复 / 无网络时重试间隔。 */
    const val POLL_MS = 400L

    fun isTransient(error: Throwable): Boolean = when (error) {
        is DownloadHttpException -> error.code == 408 || error.code == 429 || error.code in 500..599
        is IOException -> true
        else -> false
    }

    fun newBudget(graceMs: Long = GRACE_MS): NetworkRetryBudget = NetworkRetryBudget(graceMs)
}

/**
 * 单次请求操作的重试预算：同一次操作内的多次重试共享同一份 8 秒额度，
 * 成功后随 [withNetworkGrace][com.purecopy.reader.feature.download.ChapterDownloadWorker] 返回而丢弃，
 * 下一次操作重新获得完整缓冲。
 */
internal class NetworkRetryBudget(private val graceMs: Long = DownloadRetryPolicy.GRACE_MS) {
    var waitedMs: Long = 0L
        private set

    fun canRetry(): Boolean = waitedMs < graceMs

    fun nextWaitMs(): Long {
        val remaining = (graceMs - waitedMs).coerceAtLeast(0L)
        return minOf(DownloadRetryPolicy.POLL_MS, remaining).coerceAtLeast(1L)
    }

    fun consume(ms: Long) {
        waitedMs += ms.coerceAtLeast(0L)
    }
}

/**
 * 带网络缓冲的重试循环（与 Android API 解耦，便于单测）：
 * - 非瞬时错误直接抛出；
 * - 瞬时错误在 8 秒预算内等待（离线时每 400ms 探测网络，恢复即重试；在线但失败时退避 400ms 后重试）；
 * - 预算耗尽后抛出最后一次错误，由上层顺延下一话；成功则返回结果，预算随调用结束丢弃。
 */
internal suspend fun <T> withNetworkRetryGrace(
    isNetworkAvailable: () -> Boolean,
    sleeper: suspend (Long) -> Unit,
    block: suspend () -> T,
): T {
    val budget = DownloadRetryPolicy.newBudget()
    while (true) {
        try {
            return block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            currentCoroutineContext().ensureActive()
            if (!DownloadRetryPolicy.isTransient(err)) throw err
            if (!budget.canRetry()) throw err
            do {
                val step = budget.nextWaitMs()
                sleeper(step)
                budget.consume(step)
                currentCoroutineContext().ensureActive()
            } while (!isNetworkAvailable() && budget.canRetry())
            if (!budget.canRetry()) throw err
        }
    }
}

/**
 * 运行令牌校验（纯函数）：WorkManager 在网络恢复后可能自动恢复旧任务，
 * 这些旧任务必须在下发新任务/任务已失败后失效，不能再下载或改写状态，否则实际并发会超过上限。
 */
internal object DownloadRunGuard {
    fun canRun(status: String, storedToken: String, inputToken: String): Boolean =
        status == DownloadScheduler.STATUS_DOWNLOADING && storedToken == inputToken
}
