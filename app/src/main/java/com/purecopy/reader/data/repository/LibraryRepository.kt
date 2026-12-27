package com.purecopy.reader.data.repository

import android.content.Context
import com.purecopy.reader.core.database.BookshelfDao
import com.purecopy.reader.core.database.BookshelfEntity
import com.purecopy.reader.core.database.BookshelfFolderDao
import com.purecopy.reader.core.database.BookshelfFolderEntity
import com.purecopy.reader.core.database.DownloadTaskDao
import com.purecopy.reader.core.database.FolderMaintenance
import com.purecopy.reader.core.database.PureCopyDatabase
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
import androidx.room.withTransaction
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
import kotlinx.coroutines.withContext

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
    private val database: PureCopyDatabase,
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
        val now = System.currentTimeMillis()
        val id = "folder_${now}_${(1000..9999).random()}"
        val folder = BookshelfFolderEntity(
            id = id,
            name = clean,
            contentType = type.name,
            sortOrder = (existing.maxOfOrNull { it.sortOrder } ?: 0) + 1,
            createdAt = now,
            // uid 与本地 id 分开：跨设备合并时以 uid 作为稳定身份，改名称也不丢归属
            uid = id,
            updatedAt = now,
        )
        folderDao.upsert(folder)
        return folder
    }

    suspend fun renameFolder(folder: BookshelfFolderEntity, name: String) {
        val clean = name.trim()
        if (clean.isBlank()) return
        val existing = folderDao.getByType(folder.contentType)
        if (existing.any { it.id != folder.id && it.name.trim() == clean }) {
            throw IllegalStateException("已存在同名文件夹")
        }
        folderDao.rename(folder.id, clean, System.currentTimeMillis())
    }

    /** 手动调整文件夹顺序（delta = -1 左移 / +1 右移），归一化 sortOrder 并推进 updatedAt。 */
    suspend fun moveFolder(folder: BookshelfFolderEntity, delta: Int) {
        if (delta == 0) return
        val now = System.currentTimeMillis()
        database.withTransaction {
            val current = folderDao.getByType(folder.contentType)
            val previous = current.associate { it.id to it.sortOrder }
            val reordered = FolderMaintenance.move(current, folder.id, delta)
            reordered.forEach { item ->
                if (previous[item.id] != item.sortOrder) {
                    folderDao.updateSortOrder(item.id, item.sortOrder, now)
                }
            }
        }
    }

    /**
     * Deleting a folder keeps the books: they simply return to the shelf root.
     * 清归属 + 打文件夹墓碑放在同一事务里，书行同时推进 updatedAt，跨设备合并时「回到根目录」也能赢过旧备份。
     */
    suspend fun deleteFolder(folder: BookshelfFolderEntity) {
        val now = System.currentTimeMillis()
        database.withTransaction {
            bookshelfDao.clearFolder(folder.id, now)
            folderDao.markDeleted(folder.id, now)
        }
    }

    /**
     * 自愈：指向已删除/不存在文件夹的书清回根目录。
     * 覆盖旧版本删除文件夹后残留悬空 folderId、以及备份合并后孤儿引用的情况。
     */
    suspend fun repairOrphanFolderAssignments(): Int = withContext(Dispatchers.IO) {
        val activeIds = folderDao.getAll().map { it.id }.toSet()
        val orphans = FolderMaintenance.orphans(bookshelfDao.getAll(), activeIds)
        if (orphans.isEmpty()) return@withContext 0
        val now = System.currentTimeMillis()
        database.withTransaction {
            orphans.forEach { book ->
                bookshelfDao.clearFolderAssignment(book.sourceId, book.contentType, book.pathWord, now)
            }
        }
        orphans.size
    }

    /** 应用启动时异步做一次孤儿归属自愈，不阻塞首帧。 */
    fun repairOrphanFoldersAsync() {
        appScope.launch {
            runCatching { repairOrphanFolderAssignments() }
        }
    }

    suspend fun moveToFolder(item: BookshelfEntity, folderId: String) {
        bookshelfDao.setFolder(item.sourceId, item.contentType, item.pathWord, folderId)
    }

    /** 批量移动到同一文件夹（folderId 为空串 = 书架根目录）。 */
    suspend fun moveManyToFolder(items: List<BookshelfEntity>, folderId: String) {
        items.forEach { item ->
            bookshelfDao.setFolder(item.sourceId, item.contentType, item.pathWord, folderId)
        }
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

    /** 批量移出书架（只打墓碑，不影响阅读历史、进度与已下载内容）。 */
    suspend fun removeManyFromBookshelf(items: List<BookshelfEntity>) {
        if (items.isEmpty()) return
        val now = System.currentTimeMillis()
        items.forEach { item ->
            bookshelfDao.markDeleted(item.sourceId, item.contentType, item.pathWord, now)
        }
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
        // 外部导入的会话不沿用来源设备的自增主键，避免与本地已有会话 id 冲突
        sessionDao.insertAll(sessions.map { it.copy(id = 0L) })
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
     * 短时正文缓存（进程内、LRU）：预加载下一话 / 退出重进 / 来回翻卷时不再重复读盘或打网络。
     * 与 DetailCache 分开：这里只放已解析好的章节正文，不落盘。
     */
    private val contentCacheLock = Any()
    private val mangaContentCache = LinkedHashMap<String, Pair<Long, MangaChapterContent>>(16, 0.75f, true)
    private val novelContentCache = LinkedHashMap<String, Pair<Long, NovelChapterContent>>(8, 0.75f, true)

    private fun cachedManga(key: String): MangaChapterContent? = synchronized(contentCacheLock) {
        val entry = mangaContentCache[key] ?: return null
        if (System.currentTimeMillis() - entry.first > CONTENT_CACHE_TTL_MS) {
            mangaContentCache.remove(key)
            null
        } else {
            entry.second
        }
    }

    private fun putMangaCache(key: String, value: MangaChapterContent) = synchronized(contentCacheLock) {
        mangaContentCache[key] = System.currentTimeMillis() to value
        while (mangaContentCache.size > MANGA_CACHE_LIMIT) {
            mangaContentCache.remove(mangaContentCache.keys.first())
        }
    }

    private fun cachedNovel(key: String): NovelChapterContent? = synchronized(contentCacheLock) {
        val entry = novelContentCache[key] ?: return null
        if (System.currentTimeMillis() - entry.first > CONTENT_CACHE_TTL_MS) {
            novelContentCache.remove(key)
            null
        } else {
            entry.second
        }
    }

    private fun putNovelCache(key: String, value: NovelChapterContent) = synchronized(contentCacheLock) {
        novelContentCache[key] = System.currentTimeMillis() to value
        while (novelContentCache.size > NOVEL_CACHE_LIMIT) {
            novelContentCache.remove(novelContentCache.keys.first())
        }
    }

    /**
     * Offline-first manga chapter loader: checks local downloaded chapter before hitting network.
     * 文件读取 / JSON 解析全部放到 IO 线程，避免下载好的章节在进入时卡主线程；
     * 命中过的章节留在短时内存缓存里，预加载完成后再翻页可直接零等待复用。
     */
    suspend fun loadMangaChapterOfflineFirst(pathWord: String, chapterId: String): MangaChapterContent {
        val cacheKey = "${source.sourceId}:${ContentType.MANGA.name}:$pathWord:$chapterId"
        cachedManga(cacheKey)?.let { return it }
        return withContext(Dispatchers.IO) {
            val taskId = cacheKey
            val task = downloadTaskDao.getById(taskId)
            if (task != null && task.status == "COMPLETED" && task.localDir.isNotBlank()) {
                val dir = File(task.localDir)
                val metaFile = File(dir, "meta.json")
                if (metaFile.exists()) {
                    val local = runCatching {
                        val saved = json.decodeFromString<MangaChapterContent>(metaFile.readText())
                        val localPages = saved.pages.map { page ->
                            val localImg = File(dir, "page_${page.index}.img")
                            if (localImg.exists()) page.copy(localPath = localImg.absolutePath) else page
                        }
                        if (localPages.isNotEmpty() && localPages.all { it.localPath != null }) {
                            saved.copy(pages = localPages)
                        } else {
                            null
                        }
                    }.getOrNull()
                    if (local != null) {
                        putMangaCache(cacheKey, local)
                        return@withContext local
                    }
                }
            }
            source.getMangaChapterContent(pathWord, chapterId).also { putMangaCache(cacheKey, it) }
        }
    }

    /**
     * Offline-first novel volume loader: checks local downloaded JSON + images before network.
     * 正文解析体积大，读盘与 JSON 解码不放在主线程；命中后进短时缓存（预加载下一卷直接复用）。
     */
    suspend fun loadNovelVolumeOfflineFirst(pathWord: String, volumeId: String): NovelChapterContent {
        val t2s = runCatching { prefs.current().novelConvertT2S }.getOrDefault(false)
        val cacheKey = "${source.sourceId}:${ContentType.NOVEL.name}:$pathWord:$volumeId:$t2s"
        cachedNovel(cacheKey)?.let { return it }
        return withContext(Dispatchers.IO) {
            val taskId = "${source.sourceId}:${ContentType.NOVEL.name}:$pathWord:$volumeId"
            val task = downloadTaskDao.getById(taskId)
            if (task != null && task.status == "COMPLETED" && task.localDir.isNotBlank()) {
                val contentFile = File(task.localDir, "content.json")
                if (contentFile.exists()) {
                    val local = runCatching {
                        json.decodeFromString<NovelChapterContent>(contentFile.readText())
                    }.getOrNull()
                    if (local != null) {
                        putNovelCache(cacheKey, local)
                        return@withContext local
                    }
                }
            }
            source.getNovelChapterContent(pathWord, volumeId).also { putNovelCache(cacheKey, it) }
        }
    }

    private companion object {
        const val CONTENT_CACHE_TTL_MS = 15 * 60 * 1000L
        const val MANGA_CACHE_LIMIT = 12
        const val NOVEL_CACHE_LIMIT = 6
    }

    fun getDownloadRootDir(): File = File(context.filesDir, "downloads").apply { mkdirs() }
}
