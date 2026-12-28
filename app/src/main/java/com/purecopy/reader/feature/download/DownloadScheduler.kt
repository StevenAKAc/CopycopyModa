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
import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 下载调度器：**只放行固定数量的章节同时下载**。
 *
 * 队列 + 窗口：
 * - 同时只有 `parallelism`（默认 8，设置里可调 2–16）个章节在跑；
 * - 一个下完再放行下一个，队列自动往前推；
 * - 处于「需要让带宽」的场景（阅读、详情、首页/分类/排行，或整个 App 在后台）时，
 *   窗口收紧到 2，并主动把超出的在跑章节收回队列，等场景过去再放开；
 * - 其余场景（包括停留在下载管理页）按用户设定数量全速跑。
 *
 * 用 WorkManager 而不是纯内存协程，是为了进程被杀后仍能续跑；但**只在这里入队**，
 * 所以并行数始终由我们说了算。每次派发同时下发 runToken（DB 同存），
 * 网络恢复后 WorkManager 自动恢复的旧任务因令牌不匹配会直接退出，不会额外占用并发。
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

    /**
     * 当前是否处于「限制 2 路」模式（读/详情/一级浏览页或 App 在后台）。
     * 默认按「后台」处理：进程被 WorkManager 单独拉起、还没回到任何界面时也先限速，
     * 等 Activity 起来后再由 [DownloadThrottleGate] 按当前路由放开。
     */
    @Volatile
    private var throttled: Boolean = true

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

    /**
     * 场景切换：需要限制时窗口压到 2 并立刻回收多余并发；恢复全速时立刻放行下一批。
     * 每次切换都重新 pump，灵敏度不再依赖 Activity 的粗粒度 onStart/onStop。
     */
    fun setThrottled(enabled: Boolean) {
        if (throttled == enabled) return
        throttled = enabled
        pump()
    }

    fun isThrottled(): Boolean = throttled

    fun parallelism(): Int = parallelism

    /** 当前允许的同时下载数。 */
    fun effectiveLimit(): Int = DownloadConcurrency.effective(parallelism, throttled)

    /** 放行下一批排队任务（必要时先把超出的在跑任务收回队列）。可重复调用。 */
    fun pump() {
        scope.launch { pumpNow() }
    }

    private suspend fun pumpNow() = pumpMutex.withLock {
        val limit = effectiveLimit()
        val runningBefore = runCatching { dao.getByStatus(STATUS_DOWNLOADING) }.getOrDefault(emptyList())
        if (runningBefore.size > limit) {
            val wm = WorkManager.getInstance(context)
            val now = System.currentTimeMillis()
            // 早入队的保留，超出窗口的收回队列；取消操作完成后只把仍处于 DOWNLOADING 的改回 QUEUED，
            // 避免覆盖刚好已经完成的状态。
            runningBefore.drop(limit).forEach { task ->
                runCatching { wm.cancelUniqueWork(task.taskId).result.get() }
                val fresh = runCatching { dao.getById(task.taskId) }.getOrNull() ?: return@forEach
                if (fresh.status == STATUS_DOWNLOADING) {
                    // 清空运行令牌：被收回的旧 Worker 即便还在收尾也不能再写回状态
                    dao.upsert(fresh.copy(status = STATUS_QUEUED, runToken = "", updatedAt = now))
                }
            }
        }
        val running = runCatching { dao.countByStatus(STATUS_DOWNLOADING) }.getOrDefault(0)
        val capacity = limit - running
        if (capacity <= 0) return@withLock
        val queued = runCatching { dao.getQueued(capacity) }.getOrDefault(emptyList())
        for (task in queued) {
            // 先落库占位并写入本次运行令牌：WorkManager 恢复旧任务时令牌不匹配会直接退出，不会额外并发
            val token = UUID.randomUUID().toString()
            dao.upsert(
                task.copy(
                    status = STATUS_DOWNLOADING,
                    runToken = token,
                    updatedAt = System.currentTimeMillis(),
                )
            )
            val ok = runCatching {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    task.taskId,
                    ExistingWorkPolicy.REPLACE,
                    buildRequest(task.taskId, token),
                )
            }.isSuccess
            if (!ok) {
                dao.upsert(
                    task.copy(
                        status = STATUS_QUEUED,
                        runToken = "",
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
        }
    }

    /** 页与页之间让一点带宽：限制模式下不和用户抢。 */
    suspend fun paceBetweenPages() {
        if (throttled) delay(FOREGROUND_PAGE_GAP_MS)
    }

    private fun buildRequest(taskId: String, runToken: String) =
        OneTimeWorkRequestBuilder<ChapterDownloadWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setInputData(
                workDataOf(
                    "taskId" to taskId,
                    "runToken" to runToken,
                )
            )
            .addTag(TAG_DOWNLOAD)
            .build()

    companion object {
        const val DEFAULT_PARALLELISM = 8
        const val MAX_PARALLELISM = 16
        /** 限制模式下最多同时跑几话 */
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
 * 并发窗口的纯函数部分（便于单测）：需要让带宽时把窗口压到 [limit]，
 * 其余情况恢复用户设定的并发数。
 */
internal object DownloadConcurrency {
    fun effective(parallelism: Int, throttled: Boolean, limit: Int = 2): Int {
        val p = parallelism.coerceIn(1, 16)
        return if (throttled) minOf(p, limit) else p
    }
}

/**
 * 何时进入限制 2 路模式（纯函数）：
 * - 整个 App 在系统后台（进程不再有前台界面）→ 限制；
 * - 正在阅读 / 浏览详情 / 停留在首页、分类、排行三个一级界面 → 限制；
 * - 其余（书架、搜索、我的、下载管理等，包括停留在下载管理）→ 全速。
 */
object DownloadThrottlePolicy {
    fun shouldThrottle(appInForeground: Boolean, priorityRoute: Boolean): Boolean =
        !appInForeground || priorityRoute
}

/**
 * 汇总 Activity 前后台与当前导航路由，换算成调度器需要的「是否限制」。
 * 任何一边变化都立刻通知 [DownloadScheduler]，不再等下一次页面事件。
 */
@Singleton
class DownloadThrottleGate @Inject constructor(
    private val scheduler: DownloadScheduler,
) {
    @Volatile
    private var appForeground: Boolean = false

    /** 启动默认落点是首页（优先界面），先按限制模式处理，等路由回调再纠正。 */
    @Volatile
    private var priorityRoute: Boolean = true

    @Synchronized
    fun setAppForeground(foreground: Boolean) {
        if (appForeground == foreground) return
        appForeground = foreground
        apply()
    }

    @Synchronized
    fun setPriorityRoute(priority: Boolean) {
        if (priorityRoute == priority) return
        priorityRoute = priority
        apply()
    }

    private fun apply() {
        scheduler.setThrottled(DownloadThrottlePolicy.shouldThrottle(appForeground, priorityRoute))
    }
}
