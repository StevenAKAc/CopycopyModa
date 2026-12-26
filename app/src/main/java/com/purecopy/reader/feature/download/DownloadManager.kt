package com.purecopy.reader.feature.download

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.purecopy.reader.core.database.DownloadTaskDao
import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.core.network.NetworkClientManager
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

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
        dao.upsert(task.copy(status = "QUEUED", errorMessage = "", updatedAt = System.currentTimeMillis()))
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
            dao.upsert(task.copy(status = "QUEUED", errorMessage = "", updatedAt = System.currentTimeMillis()))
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
            dao.upsert(task.copy(status = DownloadScheduler.STATUS_PAUSED, updatedAt = now))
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

    /** Total footprint of the given tasks, using the memoised per-directory sizes. */
    suspend fun computeAllocationBytes(tasks: List<DownloadTaskEntity>): Long =
        withContext(Dispatchers.IO) {
            tasks.sumOf { dirSize(it.localDir, it.updatedAt) }
        }

    fun getDownloadRootDir(): File = libraryRepository.getDownloadRootDir()

    private data class SizeEntry(val stamp: Long, val bytes: Long)

    private val sizeCache = ConcurrentHashMap<String, SizeEntry>()

    private fun buildRequest(taskId: String) =
        OneTimeWorkRequestBuilder<ChapterDownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf("taskId" to taskId))
            .addTag(taskId)
            .build()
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
        val task = dao.getById(taskId) ?: return@withContext Result.success()
        // 被暂停/取消的任务：直接退出，不当作失败
        if (task.status == DownloadScheduler.STATUS_PAUSED) {
            scheduler.pump()
            return@withContext Result.success()
        }

        val dir = File(task.localDir).apply { mkdirs() }
        dao.upsert(task.copy(status = "DOWNLOADING", errorMessage = "", updatedAt = System.currentTimeMillis()))

        try {
            when (ContentType.valueOf(task.contentType)) {
                ContentType.MANGA -> downloadManga(task, dir)
                ContentType.NOVEL -> downloadNovel(task, dir)
            }
            val fresh = dao.getById(taskId) ?: task
            // 调度器调压/暂停/删除时取消 Worker：此时状态已由调用方写好，不要覆盖成 FAILED
            if (fresh.status == DownloadScheduler.STATUS_DOWNLOADING) {
                dao.upsert(
                    fresh.copy(
                        status = "COMPLETED",
                        downloadedCount = fresh.totalCount.coerceAtLeast(1),
                        totalCount = fresh.totalCount.coerceAtLeast(1),
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
            // 一话下完立刻放行下一话，队列自己往前走
            scheduler.pump()
            return@withContext Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            // 取消不是失败：让上层状态（PAUSED / QUEUED / 已删除）生效
            throw e
        } catch (err: Throwable) {
            val fresh = dao.getById(taskId) ?: task
            if (fresh.status == DownloadScheduler.STATUS_DOWNLOADING) {
                dao.upsert(
                    fresh.copy(
                        status = "FAILED",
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
     * 进度落库前重新确认状态：若任务已被暂停/取消/调度器收回队列，绝不把状态覆盖回 DOWNLOADING。
     */
    private suspend fun updateProgress(taskId: String, total: Int, downloaded: Int) {
        val fresh = dao.getById(taskId) ?: return
        if (fresh.status != DownloadScheduler.STATUS_DOWNLOADING) return
        dao.upsert(
            fresh.copy(
                status = DownloadScheduler.STATUS_DOWNLOADING,
                totalCount = total,
                downloadedCount = downloaded,
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    private suspend fun downloadManga(task: DownloadTaskEntity, dir: File) {
        val content = source.getMangaChapterContent(task.pathWord, task.chapterId)
        val total = content.pages.size
        updateProgress(task.taskId, total, 0)

        val savedPages = content.pages.mapIndexed { idx, page ->
            val outFile = File(dir, "page_${page.index}.img")
            if (!outFile.exists() || outFile.length() == 0L) {
                // 前台浏览时每页之间让一点带宽出去
                scheduler.paceBetweenPages()
                downloadUrlToFile(page.imageUrl, outFile)
            }
            // 阻塞图片下载返回后立刻检查取消，避免继续写进度/覆盖暂停状态
            currentCoroutineContext().ensureActive()
            // Progress is written at most every [PROGRESS_STEP] pages: the old code hit
            // the database for every single page, which made the download page stutter.
            if (shouldReport(idx, total)) {
                updateProgress(task.taskId, total, idx + 1)
            }
            page.copy(localPath = outFile.absolutePath)
        }

        val metaFile = File(dir, "meta.json")
        metaFile.writeText(json.encodeToString(content.copy(pages = savedPages)))
    }

    private suspend fun downloadNovel(task: DownloadTaskEntity, dir: File) {
        // 落盘保存原文（不按下载时的开关转换），离线阅读与导出时再按当前开关决定简繁
        val content = source.getNovelChapterContent(task.pathWord, task.chapterId, rawBody = true)
        val illustrations = content.blocks.filterIsInstance<NovelBlock.Illustration>()
        val total = illustrations.size + 1
        updateProgress(task.taskId, total, 1)

        val imgDir = File(dir, "images").apply { mkdirs() }
        var done = 1
        val updatedBlocks = content.blocks.mapIndexed { idx, block ->
            if (block is NovelBlock.Illustration) {
                val outFile = File(imgDir, "ill_$idx.img")
                val localPath = runCatching {
                    if (!outFile.exists() || outFile.length() == 0L) {
                        downloadUrlToFile(block.imageUrl, outFile)
                    }
                    outFile.absolutePath
                }.getOrNull()
                currentCoroutineContext().ensureActive()
                done++
                if (shouldReport(done, total)) {
                    updateProgress(task.taskId, total, done)
                }
                block.copy(localPath = localPath)
            } else {
                block
            }
        }

        File(dir, "content.json").writeText(
            json.encodeToString(content.copy(blocks = updatedBlocks))
        )
    }

    private fun shouldReport(index: Int, total: Int): Boolean =
        index == 0 || index >= total - 1 || (index + 1) % PROGRESS_STEP == 0

    private fun downloadUrlToFile(url: String, outFile: File) {
        val req = Request.Builder().url(url).get().build()
        clientManager.contentClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val bytes = resp.body?.bytes() ?: error("Empty body")
            outFile.writeBytes(bytes)
        }
    }

    private companion object {
        const val PROGRESS_STEP = 5
    }
}
