package com.purecopy.reader.data.repository

import android.content.Context
import com.purecopy.reader.core.database.BookshelfDao
import com.purecopy.reader.core.database.BookshelfEntity
import com.purecopy.reader.core.database.BookshelfFolderDao
import com.purecopy.reader.core.database.BookshelfFolderEntity
import com.purecopy.reader.core.database.DownloadTaskDao
import com.purecopy.reader.core.database.DailyStatRow
import com.purecopy.reader.core.database.HistoryWithTime
import com.purecopy.reader.core.database.ReadingSessionDao
import com.purecopy.reader.core.database.ReadingSessionEntity
import com.purecopy.reader.core.database.TopWorkRow
import com.purecopy.reader.core.database.TypeStatRow
import com.purecopy.reader.core.database.ReadingHistoryDao
import com.purecopy.reader.core.database.ReadingHistoryEntity
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.MangaChapterContent
import com.purecopy.reader.domain.model.MangaPage
import com.purecopy.reader.domain.model.NovelChapterContent
import com.purecopy.reader.domain.model.WorkDetail
import com.purecopy.reader.domain.source.ContentSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

data class UpdateCheckSummary(
    val checkedCount: Int,
    val updatedCount: Int,
    val failedCount: Int,
)

@Singleton
class LibraryRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bookshelfDao: BookshelfDao,
    private val folderDao: BookshelfFolderDao,
    private val historyDao: ReadingHistoryDao,
    private val downloadTaskDao: DownloadTaskDao,
    private val sessionDao: ReadingSessionDao,
    private val source: ContentSource,
    private val prefs: AppPreferencesRepository,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun observeBookshelf(type: ContentType?): Flow<List<BookshelfEntity>> =
        if (type == null) bookshelfDao.observeAll() else bookshelfDao.observeByType(type.name)

    fun observeHistory(type: ContentType?): Flow<List<ReadingHistoryEntity>> =
        if (type == null) historyDao.observeAll() else historyDao.observeByType(type.name)

    fun observeIsCollected(type: ContentType, pathWord: String): Flow<Boolean> =
        bookshelfDao.observeIsCollected(source.sourceId, type.name, pathWord)

    fun observeFolders(type: ContentType): Flow<List<BookshelfFolderEntity>> =
        folderDao.observeByType(type.name)

    suspend fun createFolder(type: ContentType, name: String): BookshelfFolderEntity {
        val clean = name.trim().ifBlank { "新建文件夹" }
        val existing = folderDao.getByType(type.name)
        if (existing.any { it.name == clean }) {
            throw IllegalStateException("已存在同名文件夹")
        }
        val folder = BookshelfFolderEntity(
            id = "folder_${System.currentTimeMillis()}_${(1000..9999).random()}",
            name = clean,
            contentType = type.name,
            sortOrder = (existing.maxOfOrNull { it.sortOrder } ?: 0) + 1,
        )
        folderDao.upsert(folder)
        return folder
    }

    suspend fun renameFolder(folder: BookshelfFolderEntity, name: String) {
        val clean = name.trim()
        if (clean.isBlank()) return
        folderDao.rename(folder.id, clean)
    }

    /** Deleting a folder keeps the books: they simply return to the shelf root. */
    suspend fun deleteFolder(folder: BookshelfFolderEntity) {
        bookshelfDao.clearFolder(folder.id)
        folderDao.markDeleted(folder.id)
    }

    suspend fun moveToFolder(item: BookshelfEntity, folderId: String) {
        bookshelfDao.setFolder(item.sourceId, item.contentType, item.pathWord, folderId)
    }

    suspend fun getBookshelfItem(type: ContentType, pathWord: String): BookshelfEntity? =
        bookshelfDao.getItem(source.sourceId, type.name, pathWord)

    suspend fun getHistoryItem(type: ContentType, pathWord: String): ReadingHistoryEntity? =
        historyDao.getOne(source.sourceId, type.name, pathWord)

    suspend fun toggleBookshelf(detail: WorkDetail): Boolean {
        val existing = bookshelfDao.getItem(detail.sourceId, detail.contentType.name, detail.pathWord)
        return if (existing != null) {
            bookshelfDao.markDeleted(detail.sourceId, detail.contentType.name, detail.pathWord)
            false
        } else {
            val history = historyDao.getOne(detail.sourceId, detail.contentType.name, detail.pathWord)
            bookshelfDao.upsert(
                BookshelfEntity(
                    sourceId = detail.sourceId,
                    contentType = detail.contentType.name,
                    pathWord = detail.pathWord,
                    uuid = detail.uuid,
                    title = detail.title,
                    cover = detail.cover,
                    authors = detail.authors.joinToString(" / ") { it.name },
                    lastReadChapterId = history?.chapterId.orEmpty(),
                    lastReadChapterName = history?.chapterName.orEmpty(),
                    lastReadPosition = history?.position ?: 0,
                    remoteLatestChapterId = detail.lastChapterId.orEmpty(),
                    remoteLatestChapterName = detail.lastChapterName.orEmpty(),
                    hasUpdate = false,
                    lastReadAt = history?.readAt ?: System.currentTimeMillis(),
                )
            )
            true
        }
    }

    suspend fun removeFromBookshelf(item: BookshelfEntity) {
        bookshelfDao.markDeleted(item.sourceId, item.contentType, item.pathWord)
    }

    /**
     * 退出阅读器时用：阅读器的 ViewModel 即将被回收，viewModelScope 会被取消，
     * 所以这里用进程级作用域把最后一次进度写完。
     */
    fun recordReadProgressAsync(
        type: ContentType,
        pathWord: String,
        title: String,
        cover: String,
        chapterId: String,
        chapterName: String,
        position: Int,
    ) {
        appScope.launch {
            recordReadProgress(type, pathWord, title, cover, chapterId, chapterName, position)
        }
    }

    /** 进程级作用域：给"退出即写库"这类不能随 ViewModel 一起取消的写入用。 */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun recordReadProgress(
        type: ContentType,
        pathWord: String,
        title: String,
        cover: String,
        chapterId: String,
        chapterName: String,
        position: Int,
    ) {
        val now = System.currentTimeMillis()
        historyDao.upsert(
            ReadingHistoryEntity(
                sourceId = source.sourceId,
                contentType = type.name,
                pathWord = pathWord,
                title = title,
                cover = cover,
                chapterId = chapterId,
                chapterName = chapterName,
                position = position,
                readAt = now,
            )
        )
        bookshelfDao.updateReadProgress(
            sourceId = source.sourceId,
            contentType = type.name,
            pathWord = pathWord,
            chapterId = chapterId,
            chapterName = chapterName,
            position = position,
            updatedAt = now,
        )
    }

    // ---- 阅读时长（唯一事实来源：reading_sessions） ----

    fun observeHistoryWithTime(): Flow<List<HistoryWithTime>> = sessionDao.observeHistoryWithTime()

    fun observeTypeStats(fromMillis: Long, toMillis: Long): Flow<List<TypeStatRow>> =
        sessionDao.observeTypeStats(fromMillis, toMillis)

    fun observeDailyStats(fromMillis: Long, toMillis: Long): Flow<List<DailyStatRow>> =
        sessionDao.observeDailyStats(fromMillis, toMillis)

    fun observeTopWorks(fromMillis: Long, toMillis: Long, limit: Int = 10): Flow<List<TopWorkRow>> =
        sessionDao.observeTopWorks(fromMillis, toMillis, limit)

    fun observeReadingYears(): Flow<List<Int>> = sessionDao.observeYears()

    suspend fun getReadingSessions(): List<ReadingSessionEntity> = sessionDao.getAll()

    suspend fun getWorkTimeRows(fromMillis: Long, toMillis: Long, limit: Int = 1000): List<TopWorkRow> =
        sessionDao.getTopWorks(fromMillis, toMillis, limit)

    suspend fun importReadingSessions(sessions: List<ReadingSessionEntity>) {
        if (sessions.isEmpty()) return
        sessionDao.insertAll(sessions)
    }

    suspend fun deleteHistory(type: ContentType, pathWord: String) {
        historyDao.markDeleted(source.sourceId, type.name, pathWord)
    }

    suspend fun clearHistory() = historyDao.clearAll()

    /**
     * Imports collections from logged-in CopyManga account into local bookshelf without deleting local items.
     */
    suspend fun syncRemoteCollections(): Int {
        val token = prefs.current().copyToken
        if (token.isBlank()) throw IllegalStateException("请先登录拷贝漫画账号")
        var imported = 0
        for (type in listOf(ContentType.MANGA, ContentType.NOVEL)) {
            val remoteList = runCatching { source.fetchRemoteCollections(type, token) }.getOrDefault(emptyList())
            for (work in remoteList) {
                val existing = bookshelfDao.getItem(work.sourceId, type.name, work.pathWord)
                if (existing == null) {
                    bookshelfDao.upsert(
                        BookshelfEntity(
                            sourceId = work.sourceId,
                            contentType = type.name,
                            pathWord = work.pathWord,
                            uuid = work.uuid,
                            title = work.title,
                            cover = work.cover,
                            authors = work.authors.joinToString(" / "),
                            remoteLatestChapterId = work.lastChapterId.orEmpty(),
                            remoteLatestChapterName = work.lastChapterName.orEmpty(),
                        )
                    )
                    imported++
                }
            }
        }
        return imported
    }

    /**
     * Rate-limit-friendly bookshelf update checker.
     */
    /**
     * 追更检查：并发抓取（最多 3 个同时），比原先"逐个 + 每次 delay 300ms"快数倍。
     * 单部失败不影响其余，进度通过 [onProgress] 回传。
     */
    suspend fun checkBookshelfUpdates(
        type: ContentType? = null,
        concurrency: Int = 3,
        jitterMs: Long = 0L,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): UpdateCheckSummary {
        val items = bookshelfDao.getAll().filter { type == null || it.contentType == type.name }
        if (items.isEmpty()) return UpdateCheckSummary(0, 0, 0)

        val updated = java.util.concurrent.atomic.AtomicInteger(0)
        val failed = java.util.concurrent.atomic.AtomicInteger(0)
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val permits = Semaphore(concurrency.coerceIn(1, 6))

        coroutineScope {
            items.forEach { item ->
                launch(Dispatchers.IO) {
                    // 静默追更时错峰：每部作品随机推迟一点，避免瞬时并发峰值
                    if (jitterMs > 0) {
                        delay(kotlin.random.Random.nextLong(0, jitterMs))
                    }
                    permits.withPermit {
                        val itemType = runCatching { ContentType.valueOf(item.contentType) }
                            .getOrDefault(ContentType.MANGA)
                        runCatching {
                            val detail = source.getWorkDetail(itemType, item.pathWord)
                            val remoteId = detail.lastChapterId.orEmpty()
                            val remoteName = detail.lastChapterName.orEmpty()
                            val hasNew = remoteId.isNotBlank() &&
                                remoteId != item.remoteLatestChapterId &&
                                remoteId != item.lastReadChapterId
                            if (hasNew) updated.incrementAndGet()
                            bookshelfDao.updateRemoteStatus(
                                sourceId = item.sourceId,
                                contentType = item.contentType,
                                pathWord = item.pathWord,
                                latestId = remoteId.ifBlank { item.remoteLatestChapterId },
                                latestName = remoteName.ifBlank { item.remoteLatestChapterName },
                                hasUpdate = hasNew || item.hasUpdate,
                            )
                        }.onFailure { failed.incrementAndGet() }
                    }
                    onProgress(done.incrementAndGet(), items.size)
                }
            }
        }
        return UpdateCheckSummary(items.size, updated.get(), failed.get())
    }

    /**
     * Offline-first manga chapter loader: checks local downloaded chapter before hitting network.
     */
    suspend fun loadMangaChapterOfflineFirst(pathWord: String, chapterId: String): MangaChapterContent {
        val taskId = "${source.sourceId}:${ContentType.MANGA.name}:$pathWord:$chapterId"
        val task = downloadTaskDao.getById(taskId)
        if (task != null && task.status == "COMPLETED" && task.localDir.isNotBlank()) {
            val dir = File(task.localDir)
            val metaFile = File(dir, "meta.json")
            if (metaFile.exists()) {
                runCatching {
                    val saved = json.decodeFromString<MangaChapterContent>(metaFile.readText())
                    val localPages = saved.pages.map { page ->
                        val localImg = File(dir, "page_${page.index}.img")
                        if (localImg.exists()) page.copy(localPath = localImg.absolutePath) else page
                    }
                    if (localPages.isNotEmpty() && localPages.all { it.localPath != null }) {
                        return saved.copy(pages = localPages)
                    }
                }
            }
        }
        return source.getMangaChapterContent(pathWord, chapterId)
    }

    /**
     * Offline-first novel volume loader: checks local downloaded JSON + images before network.
     */
    suspend fun loadNovelVolumeOfflineFirst(pathWord: String, volumeId: String): NovelChapterContent {
        val taskId = "${source.sourceId}:${ContentType.NOVEL.name}:$pathWord:$volumeId"
        val task = downloadTaskDao.getById(taskId)
        if (task != null && task.status == "COMPLETED" && task.localDir.isNotBlank()) {
            val contentFile = File(task.localDir, "content.json")
            if (contentFile.exists()) {
                runCatching {
                    return json.decodeFromString<NovelChapterContent>(contentFile.readText())
                }
            }
        }
        return source.getNovelChapterContent(pathWord, volumeId)
    }

    fun getDownloadRootDir(): File = File(context.filesDir, "downloads").apply { mkdirs() }
}
