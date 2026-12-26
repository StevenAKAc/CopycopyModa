package com.purecopy.reader.core.storage

import android.content.Context
import com.purecopy.reader.feature.download.ExportTempStore
import com.purecopy.reader.feature.download.TempUsage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** 清理页面展示的完整临时占用清单。 */
data class TempStorageReport(
    val exportTemp: TempUsage = TempUsage(),
    val detailWrites: TempUsage = TempUsage(),
    val backupWrites: TempUsage = TempUsage(),
    val preMergeSnapshots: TempUsage = TempUsage(),
) {
    /** 可自动回收的临时残留（导出临时 + .tmp 写入临时）。 */
    val junk: TempUsage get() = exportTemp + detailWrites + backupWrites

    val totalBytes: Long get() = junk.bytes + preMergeSnapshots.bytes
    val totalFiles: Int get() = junk.files + preMergeSnapshots.files
}

/** 一次手动清理释放掉的占用。 */
data class TempCleanupSummary(
    val exportTemp: TempUsage = TempUsage(),
    val detailWrites: TempUsage = TempUsage(),
    val backupWrites: TempUsage = TempUsage(),
    val preMergeSnapshots: TempUsage = TempUsage(),
    /** 清理后仍未能删除/清空的剩余占用（文件占用、IO 抖动时用于如实提示）。 */
    val remaining: TempUsage = TempUsage(),
) {
    val freedBytes: Long get() = exportTemp.bytes + detailWrites.bytes + backupWrites.bytes + preMergeSnapshots.bytes
    val removedFiles: Int get() = exportTemp.files + detailWrites.files + backupWrites.files + preMergeSnapshots.files
    val removedEntries: Int get() = exportTemp.entries + detailWrites.entries + backupWrites.entries + preMergeSnapshots.entries
}

/**
 * 临时/易残留文件的统一体检与清理：
 * - 导出临时残留 `cache/exports*`、`cache/epub_stage*`（活跃目录受保护，交由 ExportTempStore）；
 * - 详情缓存写入中断残留 `cache/detail_cache` 下的 `.tmp`；
 * - 备份导入前快照的 `.tmp` 写入残留与超量快照 `files/pre-merge`。
 *
 * 自动流程：启动时清掉残留 `.tmp` 并把回滚快照修剪到 7 份；
 * 手动后门：设置页「缓存与临时文件」可查看每类具体占用并一键清理（含清空回滚快照）。
 */
@Singleton
class TempStorageJanitor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val exportTempStore: ExportTempStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val autoRetryScheduled = AtomicBoolean(false)

    private val detailDir: File get() = File(context.cacheDir, "detail_cache")
    private val preMergeDir: File get() = File(context.filesDir, "pre-merge")

    /** 应用启动时调用：异步清理，不阻塞首帧。 */
    fun autoCleanupOnStartup() {
        exportTempStore.sweepAsync()
        scope.launch { autoCleanupBlocking() }
    }

    private fun autoCleanupBlocking() {
        runCatching { TempStorageRules.tmpFiles(detailDir).forEach { it.delete() } }
        runCatching { TempStorageRules.tmpFiles(preMergeDir).forEach { it.delete() } }
        runCatching { TempStorageRules.prunePreMergeSnapshots(preMergeDir) }
        // 删除失败（极少数文件占用/IO 抖动）时自动重试，不留下永久残留
        val stillLeft = TempStorageRules.tmpFiles(detailDir).isNotEmpty() ||
            TempStorageRules.tmpFiles(preMergeDir).isNotEmpty() ||
            TempStorageRules.preMergeSnapshots(preMergeDir).size > TempStorageRules.PRE_MERGE_KEEP
        if (stillLeft) scheduleAutoRetry()
    }

    private fun scheduleAutoRetry() {
        if (!autoRetryScheduled.compareAndSet(false, true)) return
        scope.launch {
            delay(AUTO_RETRY_DELAY_MS)
            autoRetryScheduled.set(false)
            autoCleanupBlocking()
        }
    }

    private companion object {
        const val AUTO_RETRY_DELAY_MS = 10_000L
    }

    /** 扫描当前可清理/可清空的占用（不删除任何东西）。 */
    suspend fun scan(): TempStorageReport = withContext(Dispatchers.IO) {
        TempStorageReport(
            exportTemp = exportTempStore.orphanUsage(),
            detailWrites = usageOfFiles(TempStorageRules.tmpFiles(detailDir)),
            backupWrites = usageOfFiles(TempStorageRules.tmpFiles(preMergeDir)),
            preMergeSnapshots = usageOfFiles(TempStorageRules.preMergeSnapshots(preMergeDir)),
        )
    }

    /** 手动清理：导出临时残留 + 详情/备份写入 .tmp（保留回滚快照与活跃导出）。 */
    suspend fun cleanupJunk(): TempCleanupSummary = withContext(Dispatchers.IO) {
        val export = exportTempStore.sweepOrphans()
        val detail = usageOfFiles(TempStorageRules.tmpFiles(detailDir), delete = true)
        val backup = usageOfFiles(TempStorageRules.tmpFiles(preMergeDir), delete = true)
        val remaining = exportTempStore.orphanUsage() +
            usageOfFiles(TempStorageRules.tmpFiles(detailDir)) +
            usageOfFiles(TempStorageRules.tmpFiles(preMergeDir))
        TempCleanupSummary(
            exportTemp = export,
            detailWrites = detail,
            backupWrites = backup,
            remaining = remaining,
        )
    }

    /** 手动清空导入前回滚快照（不可恢复）。 */
    suspend fun clearPreMergeSnapshots(): TempCleanupSummary = withContext(Dispatchers.IO) {
        val files = TempStorageRules.preMergeSnapshots(preMergeDir) + TempStorageRules.tmpFiles(preMergeDir)
        val removed = usageOfFiles(files, delete = true)
        val remaining = usageOfFiles(TempStorageRules.preMergeSnapshots(preMergeDir)) +
            usageOfFiles(TempStorageRules.tmpFiles(preMergeDir))
        TempCleanupSummary(preMergeSnapshots = removed, remaining = remaining)
    }

    private fun usageOfFiles(files: List<File>, delete: Boolean = false): TempUsage {
        var usage = TempUsage()
        files.forEach { file ->
            val size = runCatching { file.length() }.getOrDefault(0L)
            if (!delete) {
                usage += TempUsage(bytes = size, files = 1, entries = 1)
            } else {
                val ok = runCatching { file.delete() }.getOrDefault(false)
                if (ok) usage += TempUsage(bytes = size, files = 1, entries = 1)
            }
        }
        return usage
    }
}
