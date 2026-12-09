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
    @Query("SELECT * FROM bookshelf_items ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<BookshelfEntity>>

    @Query("SELECT * FROM bookshelf_items WHERE contentType = :contentType ORDER BY addedAt DESC")
    fun observeByType(contentType: String): Flow<List<BookshelfEntity>>

    @Query("SELECT * FROM bookshelf_items")
    suspend fun getAll(): List<BookshelfEntity>

    @Query(
        "SELECT * FROM bookshelf_items WHERE sourceId = :sourceId AND contentType = :contentType AND pathWord = :pathWord LIMIT 1"
    )
    suspend fun getItem(sourceId: String, contentType: String, pathWord: String): BookshelfEntity?

    @Query(
        "SELECT EXISTS(SELECT 1 FROM bookshelf_items WHERE sourceId = :sourceId AND contentType = :contentType AND pathWord = :pathWord)"
    )
    fun observeIsCollected(sourceId: String, contentType: String, pathWord: String): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: BookshelfEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<BookshelfEntity>)

    @Query(
        "DELETE FROM bookshelf_items WHERE sourceId = :sourceId AND contentType = :contentType AND pathWord = :pathWord"
    )
    suspend fun delete(sourceId: String, contentType: String, pathWord: String)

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

    @Query("UPDATE bookshelf_items SET folderId = '' WHERE folderId = :folderId")
    suspend fun clearFolder(folderId: String)

    @Query("SELECT COUNT(*) FROM bookshelf_items WHERE folderId = :folderId")
    suspend fun countInFolder(folderId: String): Int
}

@Dao
interface BookshelfFolderDao {
    @Query("SELECT * FROM bookshelf_folders WHERE contentType = :contentType ORDER BY sortOrder ASC, createdAt ASC")
    fun observeByType(contentType: String): Flow<List<BookshelfFolderEntity>>

    @Query("SELECT * FROM bookshelf_folders WHERE contentType = :contentType ORDER BY sortOrder ASC, createdAt ASC")
    suspend fun getByType(contentType: String): List<BookshelfFolderEntity>

    /** 备份用：取全部文件夹（含两种内容类型）。 */
    @Query("SELECT * FROM bookshelf_folders ORDER BY sortOrder ASC, createdAt ASC")
    suspend fun getAll(): List<BookshelfFolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(folder: BookshelfFolderEntity)

    @Query("DELETE FROM bookshelf_folders WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("UPDATE bookshelf_folders SET name = :name WHERE id = :id")
    suspend fun rename(id: String, name: String)
}

@Dao
interface ReadingHistoryDao {
    @Query("SELECT * FROM reading_history ORDER BY readAt DESC LIMIT 200")
    fun observeAll(): Flow<List<ReadingHistoryEntity>>

    @Query("SELECT * FROM reading_history WHERE contentType = :contentType ORDER BY readAt DESC LIMIT 200")
    fun observeByType(contentType: String): Flow<List<ReadingHistoryEntity>>

    @Query("SELECT * FROM reading_history")
    suspend fun getAll(): List<ReadingHistoryEntity>

    @Query(
        "SELECT * FROM reading_history WHERE sourceId = :sourceId AND contentType = :contentType AND pathWord = :pathWord LIMIT 1"
    )
    suspend fun getOne(sourceId: String, contentType: String, pathWord: String): ReadingHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ReadingHistoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<ReadingHistoryEntity>)

    @Query("DELETE FROM reading_history WHERE sourceId = :sourceId AND contentType = :contentType AND pathWord = :pathWord")
    suspend fun deleteOne(sourceId: String, contentType: String, pathWord: String)

    @Query("DELETE FROM reading_history")
    suspend fun clearAll()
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

    @Query("SELECT * FROM download_tasks WHERE status IN ('FAILED', 'PAUSED') ORDER BY createdAt ASC")
    suspend fun getFailed(): List<DownloadTaskEntity>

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
