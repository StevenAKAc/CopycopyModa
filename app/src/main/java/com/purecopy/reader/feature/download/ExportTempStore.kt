package com.purecopy.reader.feature.download

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** 一组临时文件/目录的占用与数量（纯数据）。 */
data class TempUsage(
    val bytes: Long = 0L,
    /** 文件数 */
    val files: Int = 0,
    /** 顶层条目数（目录或文件） */
    val entries: Int = 0,
) {
    val isEmpty: Boolean get() = entries == 0
    operator fun plus(other: TempUsage) = TempUsage(
        bytes = bytes + other.bytes,
        files = files + other.files,
        entries = entries + other.entries,
    )
}

/**
 * 导出临时目录的命名规则与清理策略（纯函数，便于单测）。
 *
 * 历史版本把导出成品放在 `cache/exports_<时间戳>/`、EPUB 打包临时物放在
 * `cache/epub_stage_<时间戳>/`；这些目录只要进程被杀就可能残留，因此升级后也按前缀兜底清理。
 */
internal object ExportTempCleanup {
    private val TEMP_PREFIXES = listOf("exports", "epub_stage")

    fun isTempName(name: String): Boolean = TEMP_PREFIXES.any { name.startsWith(it) }

    private fun usageOf(entry: File): TempUsage {
        if (!entry.exists()) return TempUsage()
        if (entry.isFile) {
            return TempUsage(bytes = entry.length(), files = 1, entries = 1)
        }
        var bytes = 0L
        var files = 0
        runCatching {
            entry.walkTopDown().forEach { f ->
                if (f.isFile) {
                    bytes += f.length()
                    files++
                }
            }
        }
        return TempUsage(bytes = bytes, files = files, entries = 1)
    }

    /** 统计缓存根目录下的临时目录/文件（排除受保护的活跃目录）。 */
    fun usage(cacheDir: File, protectedNames: Set<String>): TempUsage {
        val entries = cacheDir.listFiles() ?: return TempUsage()
        var total = TempUsage()
        for (entry in entries) {
            if (!isTempName(entry.name)) continue
            if (entry.name in protectedNames) continue
            total += usageOf(entry)
        }
        return total
    }

    /**
     * 删除缓存根目录下所有不在 [protectedNames] 中的导出临时目录/文件。
     * 只处理直接子项，不触碰图片缓存、OkHttp 缓存等其它缓存。
     * @return 被清理掉的条目统计（按清理前测量）。
     */
    fun cleanup(cacheDir: File, protectedNames: Set<String>): TempUsage {
        val entries = cacheDir.listFiles() ?: return TempUsage()
        var removed = TempUsage()
        for (entry in entries) {
            if (!isTempName(entry.name)) continue
            if (entry.name in protectedNames) continue
            val before = usageOf(entry)
            val ok = runCatching { entry.deleteRecursively() }.getOrDefault(false)
            if (ok) removed += before
        }
        return removed
    }

    /** 仍未被清理掉的临时条目数（用于失败重试判断）。 */
    fun countRemaining(cacheDir: File, protectedNames: Set<String>): Int =
        usage(cacheDir, protectedNames).entries
}

/**
 * 导出临时文件生命周期管理。
 *
 * - 会话目录（成品）与 EPUB 打包暂存目录统一从这里创建，并在内存里登记为活跃；
 * - 使用方用完后调用 [discardDir] 整目录删除，而不是只删文件留下空目录；
 * - 进程被杀导致内存登记丢失的残留，由应用启动时的清扫（以及失败后的重试）兜底清理；
 * - 活跃登记可避免清理竞态误删正在导出/待保存的目录。
 */
@Singleton
class ExportTempStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val activeNames = mutableSetOf<String>()
    private var retryScheduled = AtomicBoolean(false)

    /** 新建一次导出的成品目录（登记为活跃，直到调用方处理完调用 [discardDir]）。 */
    fun newExportDir(): File = createDir("exports")

    /** 新建 EPUB 打包暂存目录（用完必须在 finally 里 [discardDir]）。 */
    fun newStageDir(): File = createDir("epub_stage")

    private fun createDir(prefix: String): File {
        val name = "${prefix}_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
        synchronized(lock) { activeNames.add(name) }
        val dir = File(context.cacheDir, name)
        runCatching { dir.mkdirs() }
        return dir
    }

    /** 整目录删除并取消活跃登记；删除失败会在后续清理中再次兜底。 */
    fun discardDir(dir: File) {
        val name = dir.name
        val ok = synchronized(lock) {
            activeNames.remove(name)
            runCatching { if (!dir.exists()) true else dir.deleteRecursively() }.getOrDefault(false)
        }
        if (!ok) sweepAsync()
    }

    /** 应用启动/导出流程结束后异步清扫遗留临时目录；不会碰活跃目录。 */
    fun sweepAsync() {
        scope.launch { sweepOrphans() }
    }

    /** 当前可清理的导出临时占用（不含活跃目录），用于手动清理页面显示大小。 */
    fun orphanUsage(): TempUsage = synchronized(lock) {
        ExportTempCleanup.usage(context.cacheDir, activeNames.toSet())
    }

    /** 同步清扫（测试/需要立即回收时使用），返回被清理的占用统计。 */
    fun sweepOrphans(): TempUsage {
        val (removed, remaining) = synchronized(lock) {
            val protectedNames = activeNames.toSet()
            val removed = ExportTempCleanup.cleanup(context.cacheDir, protectedNames)
            removed to ExportTempCleanup.countRemaining(context.cacheDir, protectedNames)
        }
        // 删除失败（极少数文件占用/IO 抖动）时稍后重试；活跃目录受保护不会被计入
        if (remaining > 0) scheduleRetry()
        return removed
    }

    private fun scheduleRetry() {
        if (!retryScheduled.compareAndSet(false, true)) return
        scope.launch {
            delay(RETRY_DELAY_MS)
            retryScheduled.set(false)
            sweepOrphans()
        }
    }

    private companion object {
        const val RETRY_DELAY_MS = 10_000L
    }
}
