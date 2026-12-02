package com.purecopy.reader.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BookshelfDao {
    @Query("SELECT * FROM bookshelf_items ORDER BY hasUpdate DESC, updatedAt DESC")
    fun observeAll(): Flow<List<BookshelfEntity>>

    @Query("SELECT * FROM bookshelf_items WHERE contentType = :contentType ORDER BY hasUpdate DESC, updatedAt DESC")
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
            updatedAt = :updatedAt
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

    @Query(
        """
        UPDATE bookshelf_items
        SET remoteLatestChapterId = :latestId,
            remoteLatestChapterName = :latestName,
            hasUpdate = :hasUpdate,
            updatedAt = :updatedAt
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
        updatedAt: Long = System.currentTimeMillis(),
    )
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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: DownloadTaskEntity)

    @Query("DELETE FROM download_tasks WHERE taskId = :taskId")
    suspend fun deleteById(taskId: String)

    @Query("DELETE FROM download_tasks")
    suspend fun clearAll()
}
