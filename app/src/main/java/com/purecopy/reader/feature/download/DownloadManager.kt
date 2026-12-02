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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DownloadManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: DownloadTaskDao,
    private val libraryRepository: LibraryRepository,
) {
    fun observeAll(): Flow<List<DownloadTaskEntity>> = dao.observeAll()

    fun observeForWork(type: ContentType, pathWord: String): Flow<List<DownloadTaskEntity>> =
        dao.observeForWork(type.name, pathWord)

    suspend fun enqueueChapters(detail: WorkDetail, chapters: List<ChapterItem>) {
        val wm = WorkManager.getInstance(context)
        for (chapter in chapters) {
            val taskId = "${detail.sourceId}:${detail.contentType.name}:${detail.pathWord}:${chapter.id}"
            val existing = dao.getById(taskId)
            if (existing?.status == "COMPLETED") continue

            val dir = File(
                libraryRepository.getDownloadRootDir(),
                "${detail.contentType.name.lowercase()}/${detail.pathWord}/${chapter.id}",
            )
            dao.upsert(
                DownloadTaskEntity(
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
            )

            val request = OneTimeWorkRequestBuilder<ChapterDownloadWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setInputData(workDataOf("taskId" to taskId))
                .addTag(taskId)
                .build()

            wm.enqueueUniqueWork(taskId, ExistingWorkPolicy.REPLACE, request)
        }
    }

    suspend fun retryTask(task: DownloadTaskEntity) {
        val wm = WorkManager.getInstance(context)
        dao.upsert(task.copy(status = "QUEUED", errorMessage = "", updatedAt = System.currentTimeMillis()))
        val request = OneTimeWorkRequestBuilder<ChapterDownloadWorker>()
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .setInputData(workDataOf("taskId" to task.taskId))
            .addTag(task.taskId)
            .build()
        wm.enqueueUniqueWork(task.taskId, ExistingWorkPolicy.REPLACE, request)
    }

    suspend fun cancelAndDelete(task: DownloadTaskEntity) {
        WorkManager.getInstance(context).cancelUniqueWork(task.taskId)
        if (task.localDir.isNotBlank()) {
            runCatching { File(task.localDir).deleteRecursively() }
        }
        dao.deleteById(task.taskId)
    }

    suspend fun clearAllDownloads() {
        WorkManager.getInstance(context).cancelAllWork()
        runCatching { libraryRepository.getDownloadRootDir().deleteRecursively() }
        libraryRepository.getDownloadRootDir().mkdirs()
        dao.clearAll()
    }

    fun computeTotalStorageBytes(): Long {
        val root = libraryRepository.getDownloadRootDir()
        return root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}

@HiltWorker
class ChapterDownloadWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val dao: DownloadTaskDao,
    private val source: ContentSource,
    private val clientManager: NetworkClientManager,
) : CoroutineWorker(appContext, params) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val taskId = inputData.getString("taskId") ?: return@withContext Result.failure()
        val task = dao.getById(taskId) ?: return@withContext Result.success()

        val dir = File(task.localDir).apply { mkdirs() }
        dao.upsert(task.copy(status = "DOWNLOADING", errorMessage = "", updatedAt = System.currentTimeMillis()))

        runCatching {
            when (ContentType.valueOf(task.contentType)) {
                ContentType.MANGA -> downloadManga(task, dir)
                ContentType.NOVEL -> downloadNovel(task, dir)
            }
        }.onSuccess {
            val fresh = dao.getById(taskId) ?: task
            dao.upsert(
                fresh.copy(
                    status = "COMPLETED",
                    downloadedCount = fresh.totalCount.coerceAtLeast(1),
                    totalCount = fresh.totalCount.coerceAtLeast(1),
                    updatedAt = System.currentTimeMillis(),
                )
            )
            return@withContext Result.success()
        }.onFailure { err ->
            val fresh = dao.getById(taskId) ?: task
            dao.upsert(
                fresh.copy(
                    status = "FAILED",
                    errorMessage = err.localizedMessage ?: "下载失败",
                    updatedAt = System.currentTimeMillis(),
                )
            )
            return@withContext Result.failure()
        }
        Result.success()
    }

    private suspend fun downloadManga(task: DownloadTaskEntity, dir: File) {
        val content = source.getMangaChapterContent(task.pathWord, task.chapterId)
        val total = content.pages.size
        dao.upsert(task.copy(status = "DOWNLOADING", totalCount = total, downloadedCount = 0))

        val savedPages = content.pages.mapIndexed { idx, page ->
            val outFile = File(dir, "page_${page.index}.img")
            if (!outFile.exists() || outFile.length() == 0L) {
                downloadUrlToFile(page.imageUrl, outFile)
            }
            dao.upsert(
                task.copy(
                    status = "DOWNLOADING",
                    totalCount = total,
                    downloadedCount = idx + 1,
                    updatedAt = System.currentTimeMillis(),
                )
            )
            page.copy(localPath = outFile.absolutePath)
        }

        val metaFile = File(dir, "meta.json")
        metaFile.writeText(json.encodeToString(content.copy(pages = savedPages)))
    }

    private suspend fun downloadNovel(task: DownloadTaskEntity, dir: File) {
        val content = source.getNovelChapterContent(task.pathWord, task.chapterId)
        val illustrations = content.blocks.filterIsInstance<NovelBlock.Illustration>()
        val total = illustrations.size + 1
        dao.upsert(task.copy(status = "DOWNLOADING", totalCount = total, downloadedCount = 1))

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
                done++
                dao.upsert(
                    task.copy(
                        status = "DOWNLOADING",
                        totalCount = total,
                        downloadedCount = done,
                        updatedAt = System.currentTimeMillis(),
                    )
                )
                block.copy(localPath = localPath)
            } else {
                block
            }
        }

        File(dir, "content.json").writeText(
            json.encodeToString(content.copy(blocks = updatedBlocks))
        )
    }

    private fun downloadUrlToFile(url: String, outFile: File) {
        val req = Request.Builder().url(url).get().build()
        clientManager.contentClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val bytes = resp.body?.bytes() ?: error("Empty body")
            outFile.writeBytes(bytes)
        }
    }
}
