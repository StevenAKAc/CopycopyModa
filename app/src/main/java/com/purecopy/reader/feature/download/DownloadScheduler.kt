package com.purecopy.reader.feature.download

import android.content.Context
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.purecopy.reader.core.database.DownloadTaskDao
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 下载调度器：**只放行固定数量的章节同时下载**。
 *
 * 以前的写法是一次把几百话全部塞给 WorkManager：真实并行数由系统决定、完全不受控，
 * 结果是一堆章节同时抢网络，既容易超时失败，也把前台浏览（首页、详情、阅读器）
 * 的带宽挤干净。这里改成「排队 + 窗口」：
 *
 * - 同时只有 `parallelism`（默认 8，设置里可调 1–16）个章节在跑；
 * - 一个下完再放行下一个，队列自动往前推（不需要用户再点）；
 * - 前台有浏览活动时窗口压到 2，并在页与页之间让出一点带宽，保证前台优先。
 *
 * 用 WorkManager 而不是纯内存协程，是为了进程被杀后仍能续跑；但**只在这里入队**，
 * 所以并行数始终由我们说了算。
 */
@Singleton
class DownloadScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: DownloadTaskDao,
    private val prefs: AppPreferencesRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pumpMutex = Mutex()

    @Volatile
    private var parallelism: Int = DEFAULT_PARALLELISM

    @Volatile
    private var foreground: Boolean = false

    init {
        scope.launch {
            prefs.settings.collect { settings ->
                val next = settings.downloadParallelism.coerceIn(1, MAX_PARALLELISM)
                if (next != parallelism) {
                    parallelism = next
                    pump()
                }
            }
        }
    }

    /** 前台/后台切换：回到前台就收窄窗口，切后台再放开。 */
    fun setForeground(active: Boolean) {
        if (foreground == active) return
        foreground = active
        pump()
    }

    fun parallelism(): Int = parallelism

    /** 当前允许的同时下载数（前台时压低）。 */
    fun effectiveLimit(): Int = DownloadConcurrency.effective(parallelism, foreground)

    /** 放行下一批排队任务。可重复调用：已经跑满时会直接返回。 */
    fun pump() {
        scope.launch { pumpNow() }
    }

    private suspend fun pumpNow() = pumpMutex.withLock {
        val running = runCatching { dao.countByStatus(STATUS_DOWNLOADING) }.getOrDefault(0)
        val capacity = effectiveLimit() - running
        if (capacity <= 0) return@withLock
        val queued = runCatching { dao.getQueued(capacity) }.getOrDefault(emptyList())
        for (task in queued) {
            // 先落库占位，避免同一批任务被重复放行
            dao.upsert(task.copy(status = STATUS_DOWNLOADING, updatedAt = System.currentTimeMillis()))
            val ok = runCatching {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    task.taskId,
                    ExistingWorkPolicy.REPLACE,
                    buildRequest(task.taskId),
                )
            }.isSuccess
            if (!ok) {
                dao.upsert(task.copy(status = STATUS_QUEUED, updatedAt = System.currentTimeMillis()))
            }
        }
    }

    /** 页与页之间让一点带宽：前台浏览时不和用户抢。 */
    suspend fun paceBetweenPages() {
        if (foreground) delay(FOREGROUND_PAGE_GAP_MS)
    }

    private fun buildRequest(taskId: String) =
        OneTimeWorkRequestBuilder<ChapterDownloadWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setInputData(workDataOf("taskId" to taskId))
            .addTag(TAG_DOWNLOAD)
            .build()

    companion object {
        const val DEFAULT_PARALLELISM = 8
        const val MAX_PARALLELISM = 16
        /** 前台浏览时最多同时跑几话 */
        const val FOREGROUND_LIMIT = 2
        const val FOREGROUND_PAGE_GAP_MS = 150L

        const val STATUS_QUEUED = "QUEUED"
        const val STATUS_DOWNLOADING = "DOWNLOADING"
        const val STATUS_PAUSED = "PAUSED"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_COMPLETED = "COMPLETED"
        const val TAG_DOWNLOAD = "chapter-download"
    }
}


/**
 * 并发窗口的纯函数部分（便于单测）：前台浏览时把窗口压到 [foregroundLimit]，
 * 避免下载把前台请求的带宽抢干净；后台恢复用户设定的并发数。
 */
internal object DownloadConcurrency {
    fun effective(parallelism: Int, foreground: Boolean, foregroundLimit: Int = 2): Int {
        val p = parallelism.coerceIn(1, 16)
        return if (foreground) minOf(p, foregroundLimit) else p
    }
}
