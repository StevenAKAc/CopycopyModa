package com.purecopy.reader.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface BookshelfDao {
    /**
     * No ORDER BY on purpose: ordering is a UI concern now (see BookshelfViewModel).
     * Keeping the query order stable means a "check updates" refresh can never
     * reshuffle the shelf behind the user's back.
     */
    @Query("SELECT * FROM bookshelf_items WHERE deletedAt = 0 ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<BookshelfEntity>>

    @Query("SELECT * FROM bookshelf_items WHERE contentType = :contentType AND deletedAt = 0 ORDER BY addedAt DESC")
    fun observeByType(contentType: String): Flow<List<BookshelfEntity>>

    /** UI 用：不含墓碑。 */
    @Query("SELECT * FROM bookshelf_items WHERE deletedAt = 0")
    suspend fun getAll(): List<BookshelfEntity>

    /** 备份/合并用：含墓碑，否则删除动作没法跨设备传播。 */
    @Query("SELECT * FROM bookshelf_items")
    suspend fun getAllWithDeleted(): List<BookshelfEntity>

    @Query(
        "SELECT * FROM bookshelf_items WHERE sourceId = :sourceId AND contentType = :contentType AND pathWord = :pathWord AND deletedAt = 0 LIMIT 1"
    )
    suspend fun getItem(sourceId: String, contentType: String, pathWord: String): BookshelfEntity?

    @Query(
        "SELECT EXISTS(SELECT 1 FROM bookshelf_items WHERE sourceId = :sourceId AND contentType = :contentType AND pathWord = :pathWord AND deletedAt = 0)"
    )
    fun observeIsCollected(sourceId: String, contentType: String, pathWord: String): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: BookshelfEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<BookshelfEntity>)

    /**
     * 软删除：打墓碑而不是删行。跨设备合并时「这边删了」才能压过那边的旧数据，
     * 否则下一次合并会把书又捡回来。
     */
    @Query(
        """
        UPDATE bookshelf_items SET deletedAt = :at, updatedAt = :at
        WHERE sourceId = :sourceId AND contentType = :contentType AND pathWord = :pathWord
        """
    )
    suspend fun markDeleted(
        sourceId: String,
        contentType: String,
        pathWord: String,
        at: Long = System.currentTimeMillis(),
    )

    @Query(
        """
        UPDATE bookshelf_items
        SET lastReadChapterId = :chapterId,
            lastReadChapterName = :chapterName,
            lastReadPosition = :position,
            hasUpdate = 0,
            updatedAt = :updatedAt,
            lastReadAt = :updatedAt
        WHERE sourceId = :sourceId AND contentType = :contentType AND pathWord = :pathWord
        """
    )
    suspend fun updateReadProgress(
        sourceId: String,
        contentType: String,
        pathWord: String,
        chapterId: String,
        chapterName: String,
        position: Int,
        updatedAt: Long = System.currentTimeMillis(),
    )

    /**
     * Note: `updatedAt` is intentionally NOT touched here. It used to be written on
     * every refresh, which re-sorted the shelf (the old query ordered by it) and made
     * items jump around while a "check updates" run was in progress.
     */
    @Query(
        """
        UPDATE bookshelf_items
        SET remoteLatestChapterId = :latestId,
            remoteLatestChapterName = :latestName,
            hasUpdate = :hasUpdate
        WHERE sourceId = :sourceId AND contentType = :contentType AND pathWord = :pathWord
        """
    )
    suspend fun updateRemoteStatus(
        sourceId: String,
        contentType: String,
        pathWord: String,
        latestId: String,
        latestName: String,
        hasUpdate: Boolean,
    )

    @Query(
        """
        UPDATE bookshelf_items SET folderId = :folderId
        WHERE sourceId = :sourceId AND contentType = :contentType AND pathWord = :pathWord
        """
    )
    suspend fun setFolder(sourceId: String, contentType: String, pathWord: String, folderId: String)

    /** 删除文件夹时把书中归属清回根目录，并顺带更新 updatedAt 让「回到根目录」可随备份同步。 */
    @Query("UPDATE bookshelf_items SET folderId = '', updatedAt = :updatedAt WHERE folderId = :folderId")
    suspend fun clearFolder(folderId: String, updatedAt: Long = System.currentTimeMillis())

    /** 自愈：把指向不存在/已删除文件夹的书清回根目录。 */
    @Query(
        """
        UPDATE bookshelf_items SET folderId = '', updatedAt = :updatedAt
        WHERE sourceId = :sourceId AND contentType = :contentType AND pathWord = :pathWord
        """
    )
    suspend fun clearFolderAssignment(
        sourceId: String,
        contentType: String,
        pathWord: String,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query("SELECT COUNT(*) FROM bookshelf_items WHERE folderId = :folderId AND deletedAt = 0")
    suspend fun countInFolder(folderId: String): Int
}

@Dao
interface BookshelfFolderDao {
    @Query("SELECT * FROM bookshelf_folders WHERE contentType = :contentType AND deletedAt = 0 ORDER BY sortOrder ASC, createdAt ASC, id ASC")
    fun observeByType(contentType: String): Flow<List<BookshelfFolderEntity>>

    @Query("SELECT * FROM bookshelf_folders WHERE contentType = :contentType AND deletedAt = 0 ORDER BY sortOrder ASC, createdAt ASC, id ASC")
    suspend fun getByType(contentType: String): List<BookshelfFolderEntity>

    /** UI 用：不含墓碑。 */
    @Query("SELECT * FROM bookshelf_folders WHERE deletedAt = 0 ORDER BY sortOrder ASC, createdAt ASC, id ASC")
    suspend fun getAll(): List<BookshelfFolderEntity>

    /** 备份/合并用：含墓碑。 */
    @Query("SELECT * FROM bookshelf_folders ORDER BY sortOrder ASC, createdAt ASC, id ASC")
    suspend fun getAllWithDeleted(): List<BookshelfFolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(folder: BookshelfFolderEntity)

    /** 合并时本地重复文件夹被收敛到规范 id 后，删除旧重复行（书已重映射到规范 id）。 */
    @Query("DELETE FROM bookshelf_folders WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("UPDATE bookshelf_folders SET deletedAt = :at, updatedAt = :at WHERE id = :id")
    suspend fun markDeleted(id: String, at: Long = System.currentTimeMillis())

    /** 改名；同时把旧数据的空 uid 回填为 id，并推进 updatedAt 供跨设备按新名合并。 */
    @Query(
        """
        UPDATE bookshelf_folders
        SET name = :name,
            uid = CASE WHEN uid = '' THEN id ELSE uid END,
            updatedAt = :updatedAt
        WHERE id = :id
        """
    )
    suspend fun rename(id: String, name: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE bookshelf_folders SET sortOrder = :sortOrder, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateSortOrder(id: String, sortOrder: Int, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE bookshelf_folders SET uid = :uid WHERE id = :id")
    suspend fun setUidIfBlank(id: String, uid: String)
}

@Dao
interface ReadingHistoryDao {
    @Query("SELECT * FROM reading_history WHERE deletedAt = 0 ORDER BY readAt DESC LIMIT 200")
    fun observeAll(): Flow<List<ReadingHistoryEntity>>

    @Query("SELECT * FROM reading_history WHERE contentType = :contentType AND deletedAt = 0 ORDER BY readAt DESC LIMIT 200")
    fun observeByType(contentType: String): Flow<List<ReadingHistoryEntity>>

    @Query("SELECT * FROM reading_history WHERE deletedAt = 0")
    suspend fun getAll(): List<ReadingHistoryEntity>

    /** 备份/合并用：含墓碑。 */
    @Query("SELECT * FROM reading_history")
    suspend fun getAllWithDeleted(): List<ReadingHistoryEntity>

    @Query(
        "SELECT * FROM reading_history WHERE sourceId = :sourceId AND contentType = :contentType AND pathWord = :pathWord AND deletedAt = 0 LIMIT 1"
    )
    suspend fun getOne(sourceId: String, contentType: String, pathWord: String): ReadingHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ReadingHistoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<ReadingHistoryEntity>)

    @Query(
        """
        UPDATE reading_history SET deletedAt = :at
        WHERE sourceId = :sourceId AND contentType = :contentType AND pathWord = :pathWord
        """
    )
    suspend fun markDeleted(
        sourceId: String,
        contentType: String,
        pathWord: String,
        at: Long = System.currentTimeMillis(),
    )

    @Query("UPDATE reading_history SET deletedAt = :at WHERE deletedAt = 0")
    suspend fun clearAll(at: Long = System.currentTimeMillis())
}

@Dao
interface DownloadTaskDao {
    @Query("SELECT * FROM download_tasks ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE pathWord = :pathWord AND contentType = :contentType")
    fun observeForWork(contentType: String, pathWord: String): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE taskId = :taskId LIMIT 1")
    suspend fun getById(taskId: String): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE status = 'COMPLETED'")
    suspend fun getCompleted(): List<DownloadTaskEntity>

    /** 只取网络失败的任务；用户主动暂停的不算失败，不能被「一键重下」顺带恢复。 */
    @Query("SELECT * FROM download_tasks WHERE status = 'FAILED' ORDER BY createdAt ASC")
    suspend fun getFailed(): List<DownloadTaskEntity>

    /** 排队中的任务，按入队顺序取前 N 个：并发窗口就是靠它一批批放行。 */
    @Query("SELECT * FROM download_tasks WHERE status = 'QUEUED' ORDER BY createdAt ASC LIMIT :limit")
    suspend fun getQueued(limit: Int): List<DownloadTaskEntity>

    @Query("SELECT COUNT(*) FROM download_tasks WHERE status = :status")
    suspend fun countByStatus(status: String): Int

    /** 调度器调压用：取当前正在跑的章节（按入队顺序，决定保留哪几条）。 */
    @Query("SELECT * FROM download_tasks WHERE status = :status ORDER BY createdAt ASC")
    suspend fun getByStatus(status: String): List<DownloadTaskEntity>

    @Query("SELECT * FROM download_tasks WHERE taskId IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<DownloadTaskEntity>

    @Query("SELECT * FROM download_tasks WHERE localDir = :dir LIMIT 1")
    suspend fun getByDir(dir: String): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE contentType = :contentType AND pathWord = :pathWord")
    suspend fun getForWork(contentType: String, pathWord: String): List<DownloadTaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: DownloadTaskEntity)

    @Upsert
    suspend fun upsertAll(items: List<DownloadTaskEntity>)

    @Query("DELETE FROM download_tasks WHERE taskId = :taskId")
    suspend fun deleteById(taskId: String)

    @Query("DELETE FROM download_tasks")
    suspend fun clearAll()
}

/** 阅读历史 + 时间指标（首次 / 上次 / 累计），由 reading_sessions 聚合而来。 */
data class HistoryWithTime(
    val sourceId: String,
    val contentType: String,
    val pathWord: String,
    val title: String,
    val cover: String,
    val chapterName: String,
    val readAt: Long,
    val firstReadAt: Long?,
    val lastReadAt: Long?,
    val totalReadMillis: Long,
    val sessionCount: Int,
)

data class TypeStatRow(
    val contentType: String,
    val works: Int,
    val sessions: Int,
    val totalMillis: Long,
    val firstAt: Long?,
    val lastAt: Long?,
)

data class DailyStatRow(
    val day: String,
    val contentType: String,
    val totalMillis: Long,
)

data class TopWorkRow(
    val contentType: String,
    val pathWord: String,
    val title: String,
    val cover: String,
    val totalMillis: Long,
    val sessions: Int,
    val firstAt: Long,
    val lastAt: Long,
)

@Dao
interface ReadingSessionDao {
    @Insert
    suspend fun insert(session: ReadingSessionEntity): Long

    @Insert
    suspend fun insertAll(sessions: List<ReadingSessionEntity>)

    /** 恢复合并用：已有本地会话（带本地 id）可被远端更完整的同会话覆盖；新会话 id=0 由数据库生成。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(sessions: List<ReadingSessionEntity>)

    @Query("SELECT COUNT(*) FROM reading_sessions")
    suspend fun count(): Int

    @Query("SELECT * FROM reading_sessions ORDER BY startedAt ASC")
    suspend fun getAll(): List<ReadingSessionEntity>

    /** 有数据的自然年（本地时区），用于年度切换 */
    @Query(
        """
        SELECT DISTINCT CAST(strftime('%Y', startedAt / 1000, 'unixepoch', 'localtime') AS INTEGER) AS year
        FROM reading_sessions
        ORDER BY year DESC
        """
    )
    fun observeYears(): Flow<List<Int>>

    @Query("DELETE FROM reading_sessions")
    suspend fun clearAll()

    @Query("DELETE FROM reading_sessions WHERE startedAt < :before")
    suspend fun deleteOlderThan(before: Long)

    /**
     * 历史列表：一条 SQL 同时给出首次/上次阅读时间与累计时长，
     * 避免「历史一套数、统计页另一套数」。
     */
    @Query(
        """
        SELECT h.sourceId AS sourceId,
               h.contentType AS contentType,
               h.pathWord AS pathWord,
               h.title AS title,
               h.cover AS cover,
               h.chapterName AS chapterName,
               h.readAt AS readAt,
               MIN(s.startedAt) AS firstReadAt,
               MAX(s.endedAt) AS lastReadAt,
               IFNULL(SUM(s.durationMillis), 0) AS totalReadMillis,
               COUNT(s.id) AS sessionCount
        FROM reading_history h
        LEFT JOIN reading_sessions s
               ON s.sourceId = h.sourceId
              AND s.contentType = h.contentType
              AND s.pathWord = h.pathWord
        GROUP BY h.sourceId, h.contentType, h.pathWord
        ORDER BY h.readAt DESC
        LIMIT 500
        """
    )
    fun observeHistoryWithTime(): Flow<List<HistoryWithTime>>

    @Query(
        """
        SELECT contentType AS contentType,
               COUNT(DISTINCT pathWord) AS works,
               COUNT(*) AS sessions,
               IFNULL(SUM(durationMillis), 0) AS totalMillis,
               MIN(startedAt) AS firstAt,
               MAX(endedAt) AS lastAt
        FROM reading_sessions
        WHERE startedAt >= :fromMillis AND startedAt < :toMillis
        GROUP BY contentType
        """
    )
    fun observeTypeStats(fromMillis: Long, toMillis: Long): Flow<List<TypeStatRow>>

    @Query(
        """
        SELECT date(startedAt / 1000, 'unixepoch', 'localtime') AS day,
               contentType AS contentType,
               IFNULL(SUM(durationMillis), 0) AS totalMillis
        FROM reading_sessions
        WHERE startedAt >= :fromMillis AND startedAt < :toMillis
        GROUP BY day, contentType
        ORDER BY day ASC
        """
    )
    fun observeDailyStats(fromMillis: Long, toMillis: Long): Flow<List<DailyStatRow>>

    @Query(
        """
        SELECT contentType AS contentType,
               pathWord AS pathWord,
               title AS title,
               cover AS cover,
               IFNULL(SUM(durationMillis), 0) AS totalMillis,
               COUNT(*) AS sessions,
               MIN(startedAt) AS firstAt,
               MAX(endedAt) AS lastAt
        FROM reading_sessions
        WHERE startedAt >= :fromMillis AND startedAt < :toMillis
        GROUP BY contentType, pathWord
        ORDER BY totalMillis DESC
        LIMIT :limit
        """
    )
    fun observeTopWorks(fromMillis: Long, toMillis: Long, limit: Int): Flow<List<TopWorkRow>>

    /** 导出用：一次性取全部作品的时间汇总 */
    @Query(
        """
        SELECT contentType AS contentType,
               pathWord AS pathWord,
               title AS title,
               cover AS cover,
               IFNULL(SUM(durationMillis), 0) AS totalMillis,
               COUNT(*) AS sessions,
               MIN(startedAt) AS firstAt,
               MAX(endedAt) AS lastAt
        FROM reading_sessions
        WHERE startedAt >= :fromMillis AND startedAt < :toMillis
        GROUP BY contentType, pathWord
        ORDER BY totalMillis DESC
        LIMIT :limit
        """
    )
    suspend fun getTopWorks(fromMillis: Long, toMillis: Long, limit: Int): List<TopWorkRow>
}
