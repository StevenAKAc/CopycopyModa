package com.purecopy.reader.feature.download

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.purecopy.reader.core.database.DownloadTaskDao
import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.core.network.NetworkClientManager
import com.purecopy.reader.core.network.NetworkStatus
import com.purecopy.reader.data.repository.LibraryRepository
import com.purecopy.reader.domain.model.ChapterItem
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.NovelBlock
import com.purecopy.reader.domain.model.WorkDetail
import com.purecopy.reader.domain.source.ContentSource
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Local file-system layout for offline content:
 *
 * ```
 * downloads/
 * └── manga | novel /            <- content type
 *     └── <作品名>/               <- level 1: the work itself (issue #1)
 *         ├── <章节名>/           <- level 2: everything that belongs to a chapter
 *         │   ├── page_0.img
 *         │   └── meta.json
 *         └── <章节名>/
 * ```
 *
 * The absolute chapter directory is persisted in [DownloadTaskEntity.localDir], so
 * readers keep working even when the layout or the on-disk names change.
 */
object DownloadPaths {
    private val illegal = Regex("""[\\/:*?"<>|\u0000-\u001F]""")

    fun safeName(raw: String, fallback: String = "未命名", maxLength: Int = 60): String {
        val cleaned = illegal.replace(raw, "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.')
        val trimmed = if (cleaned.length > maxLength) cleaned.take(maxLength).trim() else cleaned
        return trimmed.ifBlank { fallback }
    }

    fun workDir(root: File, type: ContentType, workTitle: String, pathWord: String): File {
        val bucket = type.name.lowercase()
        // Keep pathWord as a fallback so two works sharing a title never collide.
        val name = safeName(workTitle, pathWord)
        return File(File(root, bucket), name)
    }
}

@Singleton
class DownloadManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: DownloadTaskDao,
    private val libraryRepository: LibraryRepository,
    private val scheduler: DownloadScheduler,
) {
    fun observeAll(): Flow<List<DownloadTaskEntity>> = dao.observeAll()

    fun observeForWork(type: ContentType, pathWord: String): Flow<List<DownloadTaskEntity>> =
        dao.observeForWork(type.name, pathWord)

    /** 某部作品的全部下载任务（含未完成）；离线详情回退时用来拼出可读章节。 */
    suspend fun getTasksForWork(type: ContentType, pathWord: String): List<DownloadTaskEntity> =
        dao.getForWork(type.name, pathWord)

    /**
     * 入队不能在页面的 viewModelScope 里跑：用户点完下载马上返回时，
     * 协程会被取消，任务只写了一半（下载管理里看着像「没进列表」）。
     */
    fun enqueueChaptersAsync(detail: WorkDetail, chapters: List<ChapterItem>) {
        enqueueScope.launch {
            runCatching { enqueueChapters(detail, chapters) }
        }
    }

    private val enqueueScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun enqueueChapters(detail: WorkDetail, chapters: List<ChapterItem>) {
        val wm = WorkManager.getInstance(context)
        val workDir = DownloadPaths.workDir(
            libraryRepository.getDownloadRootDir(),
            detail.contentType,
            detail.title,
            detail.pathWord,
        )
        // 先把所有任务一次性写进库，再排 WorkManager：
        // 逐条「查询 + 写入 + 入队」时，批量下载要几百毫秒到几秒，
        // 用户这时点进下载管理会看到空列表（或只看到已写完的一部分）。
        val existingById = dao.getForWork(detail.contentType.name, detail.pathWord).associateBy { it.taskId }
        val pending = ArrayList<DownloadTaskEntity>(chapters.size)
        for (chapter in chapters) {
            val taskId = "${detail.sourceId}:${detail.contentType.name}:${detail.pathWord}:${chapter.id}"
            val existing = existingById[taskId]
            if (existing?.status == "COMPLETED") continue
            val dir = resolveChapterDir(workDir, chapter, existing)
            pending += DownloadTaskEntity(
                taskId = taskId,
                sourceId = detail.sourceId,
                contentType = detail.contentType.name,
                pathWord = detail.pathWord,
                workTitle = detail.title,
                cover = detail.cover,
                chapterId = chapter.id,
                chapterName = chapter.name,
                status = "QUEUED",
                localDir = dir.absolutePath,
            )
        }
        if (pending.isEmpty()) return
        dao.upsertAll(pending)
        // 不再逐个塞 WorkManager：由调度器按「当前可并行数」一批批放行
        scheduler.pump()
    }

    /**
     * A chapter folder is named after the chapter; if another chapter of the same work
     * already owns that exact folder we suffix the id so nothing is overwritten.
     */
    private suspend fun resolveChapterDir(
        workDir: File,
        chapter: ChapterItem,
        existing: DownloadTaskEntity?,
    ): File {
        if (existing != null && existing.localDir.isNotBlank()) return File(existing.localDir)
        val base = DownloadPaths.safeName(chapter.name, chapter.id)
        val candidate = File(workDir, base)
        val owner = dao.getByDir(candidate.absolutePath)
        return if (owner != null && owner.chapterId != chapter.id) {
            File(workDir, "${base}_${chapter.id.takeLast(6)}")
        } else {
            candidate
        }
    }

    suspend fun retryTask(task: DownloadTaskEntity) {
        dao.upsert(
            task.copy(
                status = "QUEUED",
                runToken = "",
                errorMessage = "",
                updatedAt = System.currentTimeMillis(),
            )
        )
        scheduler.pump()
    }

    /**
     * Issue #2: re-queue every task that stopped because of a network problem.
     * Returns how many tasks were re-queued.
     */
    suspend fun retryAllFailed(): Int {
        val failed = dao.getFailed()
        if (failed.isEmpty()) return 0
        failed.forEach { task ->
            dao.upsert(
                task.copy(
                    status = "QUEUED",
                    runToken = "",
                    errorMessage = "",
                    updatedAt = System.currentTimeMillis(),
                )
            )
        }
        scheduler.pump()
        return failed.size
    }

    suspend fun cancelAndDelete(task: DownloadTaskEntity) {
        WorkManager.getInstance(context).cancelUniqueWork(task.taskId)
        if (task.localDir.isNotBlank()) {
            runCatching { File(task.localDir).deleteRecursively() }
        }
        dao.deleteById(task.taskId)
    }

    /** Deletes a whole work: every chapter folder plus its records. */
    suspend fun deleteWork(tasks: List<DownloadTaskEntity>) {
        if (tasks.isEmpty()) return
        val wm = WorkManager.getInstance(context)
        tasks.forEach { task ->
            wm.cancelUniqueWork(task.taskId)
            if (task.localDir.isNotBlank()) {
                runCatching { File(task.localDir).deleteRecursively() }
            }
            dao.deleteById(task.taskId)
        }
        // Drop the now-empty level-1 work folder as well.
        tasks.firstOrNull()?.localDir?.takeIf { it.isNotBlank() }?.let { dir ->
            runCatching { File(dir).parentFile?.delete() }
        }
    }

    // ---- 批量操作（下载管理里多选后调用）----

    /** 暂停：停下并保留已下载的分片，之后可以继续。 */
    suspend fun pauseTasks(tasks: List<DownloadTaskEntity>) {
        if (tasks.isEmpty()) return
        val wm = WorkManager.getInstance(context)
        val now = System.currentTimeMillis()
        tasks.filter { it.status != DownloadScheduler.STATUS_COMPLETED }.forEach { task ->
            wm.cancelUniqueWork(task.taskId)
            dao.upsert(task.copy(status = DownloadScheduler.STATUS_PAUSED, runToken = "", updatedAt = now))
        }
        scheduler.pump()
    }

    /** 取消：停下并清掉已下载的分片（任务记录保留，下次从头下）。 */
    suspend fun cancelTasks(tasks: List<DownloadTaskEntity>) {
        if (tasks.isEmpty()) return
        val wm = WorkManager.getInstance(context)
        val now = System.currentTimeMillis()
        tasks.filter { it.status != DownloadScheduler.STATUS_COMPLETED }.forEach { task ->
            wm.cancelUniqueWork(task.taskId)
            if (task.localDir.isNotBlank()) {
                runCatching { File(task.localDir).deleteRecursively() }
            }
            dao.upsert(
                task.copy(
                    status = DownloadScheduler.STATUS_PAUSED,
                    runToken = "",
                    downloadedCount = 0,
                    updatedAt = now,
                ),
            )
        }
        scheduler.pump()
    }

    /** 继续 / 重新排队：把选中的（未完成的）任务放回队列。 */
    suspend fun resumeTasks(tasks: List<DownloadTaskEntity>) {
        if (tasks.isEmpty()) return
        val now = System.currentTimeMillis()
        tasks.filter { it.status != DownloadScheduler.STATUS_COMPLETED }.forEach { task ->
            dao.upsert(
                task.copy(
                    status = DownloadScheduler.STATUS_QUEUED,
                    runToken = "",
                    errorMessage = "",
                    updatedAt = now,
                ),
            )
        }
        scheduler.pump()
    }

    /** 删除：停掉任务并删记录与文件。 */
    suspend fun deleteTasks(tasks: List<DownloadTaskEntity>) {
        if (tasks.isEmpty()) return
        val wm = WorkManager.getInstance(context)
        tasks.forEach { task ->
            wm.cancelUniqueWork(task.taskId)
            if (task.localDir.isNotBlank()) {
                runCatching { File(task.localDir).deleteRecursively() }
            }
            dao.deleteById(task.taskId)
        }
        scheduler.pump()
    }

    fun parallelism(): Int = scheduler.parallelism()

    suspend fun clearAllDownloads() {
        WorkManager.getInstance(context).cancelAllWork()
        runCatching { libraryRepository.getDownloadRootDir().deleteRecursively() }
        libraryRepository.getDownloadRootDir().mkdirs()
        dao.clearAll()
        scheduler.pump()
    }

    suspend fun computeTotalStorageBytes(): Long = withContext(Dispatchers.IO) {
        val root = libraryRepository.getDownloadRootDir()
        root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /**
     * Size of a single chapter folder, memoised on the task's [DownloadTaskEntity.updatedAt]
     * stamp. Without the cache every Room emission (i.e. every few downloaded pages)
     * re-walked the entire download tree and made the list stutter (issue #4).
     */
    fun dirSize(dirPath: String, stamp: Long): Long {
        if (dirPath.isBlank()) return 0L
        val cached = sizeCache[dirPath]
        if (cached != null && cached.stamp == stamp) return cached.bytes
        val dir = File(dirPath)
        val bytes = runCatching {
            if (dir.isDirectory) dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L
        }.getOrDefault(0L)
        sizeCache[dirPath] = SizeEntry(stamp, bytes)
        return bytes
    }

    fun getDownloadRootDir(): File = libraryRepository.getDownloadRootDir()

    private data class SizeEntry(val stamp: Long, val bytes: Long)

    private val sizeCache = ConcurrentHashMap<String, SizeEntry>()

}

@HiltWorker
class ChapterDownloadWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val dao: DownloadTaskDao,
    private val source: ContentSource,
    private val clientManager: NetworkClientManager,
    private val scheduler: DownloadScheduler,
) : CoroutineWorker(appContext, params) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val taskId = inputData.getString("taskId") ?: return@withContext Result.failure()
        val runToken = inputData.getString("runToken").orEmpty()
        val task = dao.getById(taskId) ?: return@withContext Result.success()
        // 只认调度器本次派发的运行令牌：网络恢复后 WorkManager 自动恢复的旧任务（已失败/已被替换）
        // 在这里直接退出，既不下载也不改状态，避免实际并发超过设定上限。
        if (!DownloadRunGuard.canRun(task.status, task.runToken, runToken)) {
            return@withContext Result.success()
        }

        val dir = File(task.localDir).apply { mkdirs() }
        // 清理上次被杀/取消留下的 .part 半成品（只清章节目录内）
        runCatching {
            dir.walkTopDown().filter { it.isFile && it.name.endsWith(".part") }.forEach { it.delete() }
        }
        dao.upsert(
            task.copy(
                status = DownloadScheduler.STATUS_DOWNLOADING,
                runToken = runToken,
                errorMessage = "",
                updatedAt = System.currentTimeMillis(),
            )
        )

        try {
            when (ContentType.valueOf(task.contentType)) {
                ContentType.MANGA -> downloadManga(task, dir, runToken)
                ContentType.NOVEL -> downloadNovel(task, dir, runToken)
            }
            val fresh = dao.getById(taskId) ?: task
            // 调度器调压/暂停/删除时取消 Worker：此时状态已由调用方写好，不要覆盖成 FAILED
            if (DownloadRunGuard.canRun(fresh.status, fresh.runToken, runToken)) {
                dao.upsert(
                    fresh.copy(
                        status = DownloadScheduler.STATUS_COMPLETED,
                        runToken = "",
                        downloadedCount = fresh.totalCount.coerceAtLeast(1),
                        totalCount = fresh.totalCount.coerceAtLeast(1),
                        errorMessage = "",
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
            // 一话下完立刻放行下一话，队列自己往前走
            scheduler.pump()
            return@withContext Result.success()
        } catch (e: CancellationException) {
            // 取消不是失败：让上层状态（PAUSED / QUEUED / 已删除）生效
            throw e
        } catch (err: Throwable) {
            // 取消期间阻塞请求可能以 IOException 形式返回：先确认协程仍有效，避免把取消误记成失败
            currentCoroutineContext().ensureActive()
            val fresh = dao.getById(taskId) ?: task
            if (DownloadRunGuard.canRun(fresh.status, fresh.runToken, runToken)) {
                dao.upsert(
                    fresh.copy(
                        status = DownloadScheduler.STATUS_FAILED,
                        runToken = "",
                        errorMessage = err.localizedMessage ?: "下载失败",
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
            scheduler.pump()
            return@withContext Result.failure()
        }
    }

    /**
     * 进度落库前重新确认状态与运行令牌：若任务已被暂停/取消/调度器收回队列/重新派发，
     * 绝不把状态覆盖回 DOWNLOADING。
     */
    private suspend fun updateProgress(taskId: String, runToken: String, total: Int, downloaded: Int) {
        val fresh = dao.getById(taskId) ?: return
        if (!DownloadRunGuard.canRun(fresh.status, fresh.runToken, runToken)) return
        dao.upsert(
            fresh.copy(
                status = DownloadScheduler.STATUS_DOWNLOADING,
                totalCount = total,
                downloadedCount = downloaded,
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    /** 执行中再次确认任务仍属于本次运行：被调度器收回/暂停/替换后立刻停止，不再继续下页。 */
    private suspend fun ensureRunCurrent(taskId: String, runToken: String) {
        val fresh = dao.getById(taskId) ?: throw CancellationException("download task removed")
        if (!DownloadRunGuard.canRun(fresh.status, fresh.runToken, runToken)) {
            throw CancellationException("download run superseded")
        }
    }

    private fun isNetworkAvailable(): Boolean = NetworkStatus.isOnline(applicationContext)

    /**
     * 网络不稳定缓冲：当前操作遇到瞬时网络错误时，不立刻失败退出，而是先原地等待网络恢复
     * （最多 8 秒，每 400ms 探测），恢复后立即重试当前请求；超过缓冲期才向上抛错顺延下一话。
     * 等待/重试期间若协程被取消（用户暂停、调度器收回、WorkManager 停止），会立刻抛出取消异常。
     */
    private suspend fun <T> withNetworkGrace(block: suspend () -> T): T =
        withNetworkRetryGrace(
            isNetworkAvailable = ::isNetworkAvailable,
            sleeper = { delay(it) },
            block = block,
        )

    private suspend fun downloadManga(task: DownloadTaskEntity, dir: File, runToken: String) {
        val content = withNetworkGrace {
            ensureRunCurrent(task.taskId, runToken)
            source.getMangaChapterContent(task.pathWord, task.chapterId)
        }
        val total = content.pages.size
        updateProgress(task.taskId, runToken, total, 0)

        val savedPages = content.pages.mapIndexed { idx, page ->
            val outFile = File(dir, "page_${page.index}.img")
            if (!outFile.exists() || outFile.length() == 0L) {
                // 前台浏览时每页之间让一点带宽出去
                scheduler.paceBetweenPages()
                withNetworkGrace {
                    ensureRunCurrent(task.taskId, runToken)
                    downloadUrlToFile(page.imageUrl, outFile)
                }
            }
            // 阻塞图片下载返回后立刻检查取消，避免继续写进度/覆盖暂停状态
            currentCoroutineContext().ensureActive()
            // Progress is written at most every [PROGRESS_STEP] pages: the old code hit
            // the database for every single page, which made the download page stutter.
            if (shouldReport(idx, total)) {
                updateProgress(task.taskId, runToken, total, idx + 1)
            }
            page.copy(localPath = outFile.absolutePath)
        }

        ensureRunCurrent(task.taskId, runToken)
        val metaFile = File(dir, "meta.json")
        metaFile.writeText(json.encodeToString(content.copy(pages = savedPages)))
    }

    private suspend fun downloadNovel(task: DownloadTaskEntity, dir: File, runToken: String) {
        // 落盘保存原文（不按下载时的开关转换），离线阅读与导出时再按当前开关决定简繁
        val content = withNetworkGrace {
            ensureRunCurrent(task.taskId, runToken)
            source.getNovelChapterContent(task.pathWord, task.chapterId, rawBody = true)
        }
        val illustrations = content.blocks.filterIsInstance<NovelBlock.Illustration>()
        val total = illustrations.size + 1
        updateProgress(task.taskId, runToken, total, 1)

        val imgDir = File(dir, "images").apply { mkdirs() }
        var done = 1
        val updatedBlocks = content.blocks.mapIndexed { idx, block ->
            if (block is NovelBlock.Illustration) {
                val outFile = File(imgDir, "ill_$idx.img")
                if (!outFile.exists() || outFile.length() == 0L) {
                    withNetworkGrace {
                        ensureRunCurrent(task.taskId, runToken)
                        downloadUrlToFile(block.imageUrl, outFile)
                    }
                }
                currentCoroutineContext().ensureActive()
                done++
                if (shouldReport(done, total)) {
                    updateProgress(task.taskId, runToken, total, done)
                }
                block.copy(localPath = outFile.absolutePath)
            } else {
                block
            }
        }

        ensureRunCurrent(task.taskId, runToken)
        File(dir, "content.json").writeText(
            json.encodeToString(content.copy(blocks = updatedBlocks))
        )
    }

    private fun shouldReport(index: Int, total: Int): Boolean =
        index == 0 || index >= total - 1 || (index + 1) % PROGRESS_STEP == 0

    /**
     * 可取消的图片下载：用 OkHttp 异步 enqueue，协程取消时立刻 cancel 底层 Call，
     * 避免调度器收回任务后旧请求还在后台占带宽（低端机上会表现为实际并发超过上限）。
     * 先写 `.part` 再改名，进程被杀/取消不会留下被误当成完整页的半截文件。
     */
    private suspend fun downloadUrlToFile(url: String, outFile: File) {
        val request = Request.Builder().url(url).get().build()
        val call = clientManager.contentClient.newCall(request)
        val bytes = suspendCancellableCoroutine<ByteArray> { cont ->
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (!cont.isActive) return
                        if (!resp.isSuccessful) {
                            cont.resumeWithException(DownloadHttpException(resp.code))
                            return
                        }
                        val data = runCatching { resp.body?.bytes() ?: throw IOException("Empty body") }
                        data.onSuccess { if (cont.isActive) cont.resume(it) }
                            .onFailure { if (cont.isActive) cont.resumeWithException(it) }
                    }
                }
            })
        }
        currentCoroutineContext().ensureActive()
        val parent = outFile.parentFile
        parent?.mkdirs()
        val tmp = File(parent, outFile.name + ".part")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(outFile)) {
                outFile.writeBytes(bytes)
            }
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
    }

    private companion object {
        const val PROGRESS_STEP = 5
    }
}
