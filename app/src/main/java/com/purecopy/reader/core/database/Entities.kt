package com.purecopy.reader.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(
    tableName = "bookshelf_items",
    primaryKeys = ["sourceId", "contentType", "pathWord"],
)
data class BookshelfEntity(
    val sourceId: String = "copymanga",
    val contentType: String, // "MANGA" or "NOVEL"
    val pathWord: String,
    val uuid: String = "",
    val title: String,
    val cover: String,
    val authors: String = "",
    val lastReadChapterId: String = "",
    val lastReadChapterName: String = "",
    val lastReadPosition: Int = 0, // manga page index OR novel char offset
    val remoteLatestChapterId: String = "",
    val remoteLatestChapterName: String = "",
    val hasUpdate: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** User-created folder id; blank means it lives at the bookshelf root. */
    val folderId: String = "",
    /**
     * Timestamp of the last "interaction" used for the default reading-history ordering.
     * Set when the book is added and bumped every time reading progress is recorded.
     */
    val lastReadAt: Long = System.currentTimeMillis(),
    /** 墓碑：>0 表示这条已被删除（跨设备合并要靠它，防止「删了又回来」） */
    val deletedAt: Long = 0L,
)

/**
 * User-created bookshelf folder. Folders are scoped per content type so that the
 * manga shelf and the novel shelf keep independent structures.
 */
@Serializable
@Entity(tableName = "bookshelf_folders")
data class BookshelfFolderEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val contentType: String,
    val sortOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    /** 墓碑：>0 表示已删除 */
    val deletedAt: Long = 0L,
)

@Serializable
@Entity(
    tableName = "reading_history",
    primaryKeys = ["sourceId", "contentType", "pathWord"],
)
data class ReadingHistoryEntity(
    val sourceId: String = "copymanga",
    val contentType: String,
    val pathWord: String,
    val title: String,
    val cover: String,
    val chapterId: String,
    val chapterName: String,
    val position: Int = 0,
    val readAt: Long = System.currentTimeMillis(),
    /** 墓碑：>0 表示这条已被删除 */
    val deletedAt: Long = 0L,
)

@Serializable
@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey
    val taskId: String, // "$sourceId:$contentType:$pathWord:$chapterId"
    val sourceId: String = "copymanga",
    val contentType: String,
    val pathWord: String,
    val workTitle: String,
    val cover: String,
    val chapterId: String,
    val chapterName: String,
    val status: String, // QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED
    val downloadedCount: Int = 0,
    val totalCount: Int = 0,
    val localDir: String = "",
    val errorMessage: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

/**
 * 阅读时长会话：**唯一的时间事实来源**。
 *
 * 每次进入阅读器到退出记一条（不足 10 秒的误触不记）。
 * 统计、历史列表的时间指标、热力图、导出全部由这张表聚合得出，不再各自维护计数器，
 * 避免出现「历史说读了 3 小时、统计页说 5 小时」这类数据冲突。
 */
@Serializable
@Entity(
    tableName = "reading_sessions",
    indices = [
        Index("startedAt"),
        Index(value = ["contentType", "pathWord"]),
    ],
)
data class ReadingSessionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val sourceId: String = "copymanga",
    val contentType: String,
    val pathWord: String,
    val title: String = "",
    val cover: String = "",
    val startedAt: Long,
    val endedAt: Long,
    val durationMillis: Long,
)
