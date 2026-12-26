package com.purecopy.reader.feature.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.purecopy.reader.MainActivity
import com.purecopy.reader.R
import com.purecopy.reader.core.database.DownloadTaskDao
import com.purecopy.reader.core.database.DownloadTaskEntity
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.LinkedHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/** 一个下载作品组的实时进度（纯计算，便于单测）。 */
data class DownloadGroupProgress(
    val percent: Int,
    val completedChapters: Int,
    val totalChapters: Int,
    val currentChapterName: String?,
    val currentChapterDetail: String?,
)

internal object TaskProgressMath {

    fun groupKey(task: DownloadTaskEntity): String =
        "${task.sourceId}|${task.contentType}|${task.pathWord}"

    fun isActive(task: DownloadTaskEntity): Boolean =
        task.status == DownloadScheduler.STATUS_QUEUED || task.status == DownloadScheduler.STATUS_DOWNLOADING

    /**
     * 总进度 = 已完成章节记 1，正在下载的章节按 已下载/总数 折算，排队/失败/暂停记 0。
     * 这样进度条在单话内部也会随页数实时前进，而不是只在整话完成时跳一下。
     */
    fun progressOf(tasks: List<DownloadTaskEntity>): DownloadGroupProgress {
        if (tasks.isEmpty()) {
            return DownloadGroupProgress(0, 0, 0, null, null)
        }
        var done = 0f
        tasks.forEach { task ->
            when (task.status) {
                DownloadScheduler.STATUS_COMPLETED -> done += 1f
                DownloadScheduler.STATUS_DOWNLOADING -> {
                    val total = task.totalCount
                    if (total > 0) {
                        done += (task.downloadedCount.toFloat() / total).coerceIn(0f, 1f)
                    }
                }
            }
        }
        val percent = ((done / tasks.size) * 100f).roundToInt().coerceIn(0, 100)
        val current = tasks
            .filter { it.status == DownloadScheduler.STATUS_DOWNLOADING }
            .maxByOrNull { it.updatedAt }
        return DownloadGroupProgress(
            percent = percent,
            completedChapters = tasks.count { it.status == DownloadScheduler.STATUS_COMPLETED },
            totalChapters = tasks.size,
            currentChapterName = current?.chapterName,
            currentChapterDetail = current?.let { t ->
                if (t.totalCount > 0) "${t.downloadedCount}/${t.totalCount}" else null
            },
        )
    }

    /** 主活跃任务：优先有 DOWNLOADING 的组（最早开始的），否则取最早排队的组。 */
    fun primaryActiveGroup(activeGroups: Map<String, List<DownloadTaskEntity>>): Map.Entry<String, List<DownloadTaskEntity>>? {
        if (activeGroups.isEmpty()) return null
        val downloading = activeGroups.entries
            .filter { (_, list) -> list.any { it.status == DownloadScheduler.STATUS_DOWNLOADING } }
            .minByOrNull { (_, list) ->
                list.filter { it.status == DownloadScheduler.STATUS_DOWNLOADING }.minOfOrNull { it.createdAt } ?: Long.MAX_VALUE
            }
        return downloading ?: activeGroups.entries.minByOrNull { (_, list) -> list.minOfOrNull { it.createdAt } ?: Long.MAX_VALUE }
    }
}

/**
 * 下载 / 导出任务通知中心。
 *
 * - 进度通知只有一个活跃槽（固定 ID）：显示当前活跃任务对应作品的总进度，实时更新进度条；
 * - 完成后在原位置变成「已完成」（单任务时），或者为已完成的作品保留各自的完成通知；
 *   多本连续/同时完成时逐个展示、互不顶掉；
 * - 所有任务通知加入同一通知组并提供组摘要，配合系统自动折叠/展开；
 * - 导出任务同样走这一套（进度 + 完成）。
 */
@Singleton
class TaskNotificationCenter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: DownloadTaskDao,
    private val exportCenter: ExportCenter,
) {
    private data class SlotContent(
        val title: String,
        val text: String,
        val inProgress: Boolean,
        val percent: Int? = null,
        val indeterminate: Boolean = false,
    )

    private sealed interface ActiveDesc {
        val owner: String
        val startedAt: Long
        val content: SlotContent
    }

    private data class DownloadActive(
        override val owner: String,
        override val startedAt: Long,
        override val content: SlotContent,
    ) : ActiveDesc

    private data class ExportActive(
        override val owner: String,
        override val startedAt: Long,
        override val content: SlotContent,
    ) : ActiveDesc

    private data class FinishedEvent(
        val slotKey: String,
        val content: SlotContent,
        /** 是否是刚才活跃槽里正在展示的那一个（单任务完成时原地更新） */
        val matchesActiveSlot: Boolean,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val manager: NotificationManager by lazy {
        context.getSystemService(NotificationManager::class.java)
    }

    private var started = false
    private var serviceRunning = false

    private var activeSlotOwner: String? = null
    private var activeSlotKind: SlotKind? = null
    private var activeSlotContent: SlotContent? = null

    private enum class SlotKind { PROGRESS, FINISHED }

    private var lastActiveDownloadKeys: Set<String> = emptySet()
    private var lastExportRunning = false

    /** 非活跃槽（已完成/中断）的通知 ID，按作品键复用，防止重复刷屏。 */
    private val finishedSlotIds = LinkedHashMap<String, Int>()
    private var nextSlotId = SLOT_ID_BASE

    /** 当前应显示的通知内容（用于摘要与前景服务兜底）。 */
    private val visibleSnapshots = LinkedHashMap<Int, SlotContent>()

    fun start() {
        if (started) return
        started = true
        instance = this
        ensureChannels()
        scope.launch {
            combine(dao.observeAll(), exportCenter.state) { tasks, exp -> tasks to exp }
                .collect { (tasks, exp) -> onSnapshot(tasks, exp) }
        }
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "下载与导出任务",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "下载与导出的进度和完成通知"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    @Synchronized
    private fun onSnapshot(tasks: List<DownloadTaskEntity>, exportState: ExportCenter.State) {
        val groups = tasks.groupBy { TaskProgressMath.groupKey(it) }
        val activeGroups = groups.filterValues { list -> list.any { TaskProgressMath.isActive(it) } }

        val events = ArrayList<FinishedEvent>()
        // 下载：之前活跃、现在没有排队/下载中的组 = 结束（完成 / 中断）
        for (key in lastActiveDownloadKeys) {
            if (key in activeGroups) continue
            val list = groups[key] ?: continue
            if (list.any { TaskProgressMath.isActive(it) }) continue
            val completed = list.count { it.status == DownloadScheduler.STATUS_COMPLETED }
            val failed = list.count { it.status == DownloadScheduler.STATUS_FAILED }
            val owner = "dl:$key"
            val title = list.maxByOrNull { it.updatedAt }?.workTitle.orEmpty()
            when {
                completed == list.size && list.isNotEmpty() -> events += FinishedEvent(
                    slotKey = owner,
                    content = SlotContent(
                        title = "《$title》下载完成",
                        text = "共 ${list.size} 话已离线，可随时阅读",
                        inProgress = false,
                    ),
                    matchesActiveSlot = activeSlotOwner == owner,
                )
                failed > 0 -> events += FinishedEvent(
                    slotKey = owner,
                    content = SlotContent(
                        title = "《$title》下载中断",
                        text = "$failed 话因网络问题失败，可在下载管理中重试",
                        inProgress = false,
                    ),
                    matchesActiveSlot = activeSlotOwner == owner,
                )
            }
        }

        // 导出：Running -> Done / Failed
        val exportRunning = exportState is ExportCenter.State.Running
        if (lastExportRunning && !exportRunning) {
            when (exportState) {
                is ExportCenter.State.Done -> events += FinishedEvent(
                    slotKey = "ex:${exportState.workTitle}",
                    content = SlotContent(
                        title = "《${exportState.workTitle}》导出完成",
                        text = exportState.message,
                        inProgress = false,
                    ),
                    matchesActiveSlot = activeSlotOwner == EXPORT_ACTIVE_OWNER,
                )
                is ExportCenter.State.Failed -> events += FinishedEvent(
                    slotKey = "ex:${exportState.workTitle}",
                    content = SlotContent(
                        title = "《${exportState.workTitle}》导出失败",
                        text = exportState.message,
                        inProgress = false,
                    ),
                    matchesActiveSlot = activeSlotOwner == EXPORT_ACTIVE_OWNER,
                )
                else -> Unit
            }
        }

        lastActiveDownloadKeys = activeGroups.keys
        lastExportRunning = exportRunning

        val downloadPrimary = TaskProgressMath.primaryActiveGroup(activeGroups)
        val exportActive = exportState as? ExportCenter.State.Running
        val active: ActiveDesc? = downloadPrimary?.let { (key, list) ->
            val p = TaskProgressMath.progressOf(list)
            val title = list.maxByOrNull { it.updatedAt }?.workTitle.orEmpty()
            val detail = buildString {
                append("总进度 ${p.percent}%")
                append(" · 已完成 ${p.completedChapters}/${p.totalChapters} 话")
                p.currentChapterName?.takeIf { it.isNotBlank() }?.let { name ->
                    append(" · 当前：")
                    append(name)
                    p.currentChapterDetail?.let { append("（$it）") }
                }
            }
            DownloadActive(
                owner = "dl:$key",
                startedAt = list.minOfOrNull { it.createdAt } ?: 0L,
                content = SlotContent(
                    title = "正在下载《$title》",
                    text = detail,
                    inProgress = true,
                    percent = p.percent,
                ),
            )
        } ?: exportActive?.let { st ->
            val total = st.total
            val percent = if (total > 0) ((st.done.toFloat() / total) * 100f).roundToInt().coerceIn(0, 100) else 0
            val text = when {
                st.currentName.isNotBlank() && total > 0 ->
                    "正在生成 ${st.currentName}（${(st.done + 1).coerceAtMost(total)}/$total）"
                total > 0 -> "已完成 ${st.done}/$total 个文件"
                else -> "正在准备导出内容…"
            }
            ExportActive(
                owner = EXPORT_ACTIVE_OWNER,
                startedAt = st.startedAt,
                content = SlotContent(
                    title = "正在导出《${st.workTitle}》",
                    text = text,
                    inProgress = true,
                    percent = if (total > 0) percent else null,
                    indeterminate = total <= 0,
                ),
            )
        }

        if (active != null) {
            // 活跃槽要换内容：如果旧内容是「已完成/中断」的独立通知，先挪到自己的固定槽位，别被覆盖
            if (activeSlotKind == SlotKind.FINISHED) {
                val oldOwner = activeSlotOwner
                val oldContent = activeSlotContent
                if (oldOwner != null && oldContent != null) {
                    postFinished(oldOwner, oldContent)
                }
            }
            postActive(active.content, ongoing = true)
            activeSlotOwner = active.owner
            activeSlotKind = SlotKind.PROGRESS
            activeSlotContent = active.content
            events.forEach { postFinished(it.slotKey, it.content) }
            ensureService(true)
        } else if (events.isNotEmpty()) {
            val inPlace = events.firstOrNull { it.matchesActiveSlot } ?: events.first()
            postActive(inPlace.content, ongoing = false)
            activeSlotOwner = inPlace.slotKey
            activeSlotKind = SlotKind.FINISHED
            activeSlotContent = inPlace.content
            events.filter { it !== inPlace }.forEach { postFinished(it.slotKey, it.content) }
            ensureService(false)
        } else if (activeSlotKind == SlotKind.PROGRESS) {
            // 没有完成、也没有新的活跃任务（例如全部暂停/取消/删除）：撤掉进度通知
            cancelSlot(ACTIVE_ID)
            activeSlotOwner = null
            activeSlotKind = null
            activeSlotContent = null
            ensureService(false)
        } else {
            // 保持现有已完成通知可见；服务不再需要前景
            ensureService(false)
        }
        updateSummary()
    }

    private fun postActive(content: SlotContent, ongoing: Boolean) {
        post(ACTIVE_ID, content, ongoing)
    }

    private fun postFinished(slotKey: String, content: SlotContent) {
        val id = finishedSlotIds[slotKey] ?: run {
            val assigned = nextSlotId++
            finishedSlotIds[slotKey] = assigned
            // 限制历史完成通知数量，避免无限堆积
            while (finishedSlotIds.size > MAX_FINISHED_SLOTS) {
                val oldest = finishedSlotIds.entries.first()
                finishedSlotIds.remove(oldest.key)
                cancelSlot(oldest.value)
            }
            assigned
        }
        post(id, content, ongoing = false)
    }

    private fun post(id: Int, content: SlotContent, ongoing: Boolean) {
        val notification = buildNotification(id, content, ongoing)
        runCatching { manager.notify(id, notification) }
        visibleSnapshots[id] = content
        refreshSummaryOnly()
    }

    private fun cancelSlot(id: Int) {
        runCatching { manager.cancel(id) }
        visibleSnapshots.remove(id)
    }

    private fun notifySummary() {
        // 仅由 post/cancel 之后的统一刷新调用
    }

    private fun refreshSummaryOnly() {
        // 合并到 updateSummary 的时机：每次 post 后刷新，保证摘要与子通知同步
        updateSummaryInternal()
    }

    private fun updateSummary() {
        updateSummaryInternal()
    }

    private fun updateSummaryInternal() {
        val children = visibleSnapshots.entries
            .filter { it.key != SUMMARY_ID }
            .toList()
        if (children.size <= 1) {
            runCatching { manager.cancel(SUMMARY_ID) }
            return
        }
        val lines = children.take(MAX_SUMMARY_LINES).map { (_, c) -> "${c.title} · ${c.text}" }
        val style = NotificationCompat.InboxStyle()
            .setBigContentTitle("下载与导出任务")
            .setSummaryText("共 ${children.size} 项")
        lines.forEach { style.addLine(it) }
        val summary = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("下载与导出任务")
            .setContentText("进行中与已完成的任务")
            .setStyle(style)
            .setContentIntent(openAppIntent())
            .setGroup(GROUP_KEY)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(false)
            .build()
        runCatching { manager.notify(SUMMARY_ID, summary) }
    }

    private fun buildNotification(id: Int, content: SlotContent, ongoing: Boolean): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.text))
            .setContentIntent(openAppIntent())
            .setGroup(GROUP_KEY)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setDeleteIntent(dismissIntent(id))
            .setAutoCancel(!ongoing)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(content.inProgress)
            .setSilent(content.inProgress)
            .setCategory(if (content.inProgress) NotificationCompat.CATEGORY_PROGRESS else NotificationCompat.CATEGORY_STATUS)
            .setPriority(if (content.inProgress) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT)
        if (content.inProgress) {
            if (content.indeterminate || content.percent == null) {
                builder.setProgress(0, 0, true)
            } else {
                builder.setProgress(100, content.percent.coerceIn(0, 100), false)
            }
        }
        return builder.build()
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun dismissIntent(id: Int): PendingIntent {
        val intent = Intent(context, TaskDismissReceiver::class.java).apply {
            action = ACTION_DISMISS
            putExtra(EXTRA_NOTIFICATION_ID, id)
        }
        return PendingIntent.getBroadcast(
            context,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureService(want: Boolean) {
        if (want == serviceRunning) return
        if (want) {
            val ok = runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, TaskForegroundService::class.java),
                )
            }.isSuccess
            // 后台启动受限时仍保留普通通知，等下次回到前台再起前台服务
            serviceRunning = ok
        } else {
            serviceRunning = false
            // 让服务自己 stopForeground(DETACH) + stopSelf：结束前台态但保留通知栏里的完成通知
            runCatching {
                context.startService(
                    Intent(context, TaskForegroundService::class.java)
                        .setAction(TaskForegroundService.ACTION_STOP),
                )
            }.onFailure {
                // 后台 startService 受限时直接停服务会连带清掉前台通知：
                // 先把已完成内容挪到独立槽位持久保留，再停止服务
                val owner = activeSlotOwner
                val content = activeSlotContent
                if (activeSlotKind == SlotKind.FINISHED && owner != null && content != null) {
                    postFinished(owner, content)
                }
                cancelSlot(ACTIVE_ID)
                activeSlotOwner = null
                activeSlotKind = null
                activeSlotContent = null
                updateSummaryInternal()
                runCatching { context.stopService(Intent(context, TaskForegroundService::class.java)) }
            }
        }
    }

    /** 供前台服务启动时立即挂通知；保证 5 秒内 startForeground。 */
    @Synchronized
    fun buildForegroundNotification(): Notification {
        val content = activeSlotContent?.takeIf { it.inProgress } ?: SlotContent(
            title = "正在后台处理任务",
            text = "下载与导出会继续进行",
            inProgress = true,
            indeterminate = true,
        )
        return buildNotification(ACTIVE_ID, content, ongoing = true)
    }

    @Synchronized
    fun onSlotDismissed(id: Int) {
        visibleSnapshots.remove(id)
        if (id == ACTIVE_ID) {
            activeSlotOwner = null
            activeSlotKind = null
            activeSlotContent = null
        } else {
            val entry = finishedSlotIds.entries.firstOrNull { it.value == id } ?: return
            finishedSlotIds.remove(entry.key)
        }
        updateSummaryInternal()
    }

    @Synchronized
    fun onServiceDestroyed() {
        serviceRunning = false
    }

    companion object {
        const val CHANNEL_ID = "copycopy_task_status"
        const val GROUP_KEY = "com.purecopy.reader.task_group"
        const val ACTIVE_ID = 1001
        const val SUMMARY_ID = 1000
        const val SLOT_ID_BASE = 2000
        const val MAX_FINISHED_SLOTS = 24
        const val MAX_SUMMARY_LINES = 5
        const val EXPORT_ACTIVE_OWNER = "ex:active"
        const val ACTION_DISMISS = "com.purecopy.reader.action.DISMISS_TASK"
        const val EXTRA_NOTIFICATION_ID = "notification_id"

        @Volatile
        internal var instance: TaskNotificationCenter? = null
    }
}

/** 用户划掉完成通知时更新组摘要。 */
class TaskDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val id = intent?.getIntExtra(TaskNotificationCenter.EXTRA_NOTIFICATION_ID, -1) ?: -1
        if (id >= 0) TaskNotificationCenter.instance?.onSlotDismissed(id)
    }
}

/**
 * 下载/导出专用前台服务：只要有下载或导出在跑就保活进程，让任务在系统后台继续。
 * 通知内容由 [TaskNotificationCenter] 统一维护，服务本身只负责 startForeground 与退出时保留通知。
 */
@AndroidEntryPoint
class TaskForegroundService : Service() {

    @Inject
    lateinit var center: TaskNotificationCenter

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // 先摘掉前台身份但保留通知（此时已完成通知已写到同一 ID），再正常结束服务
            stopForeground(STOP_FOREGROUND_DETACH)
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(TaskNotificationCenter.ACTIVE_ID, center.buildForegroundNotification())
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        center.onServiceDestroyed()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.purecopy.reader.action.STOP_TASK_SERVICE"
    }
}
