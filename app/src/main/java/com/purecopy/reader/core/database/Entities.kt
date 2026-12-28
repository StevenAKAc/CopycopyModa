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
    /**
     * 跨设备稳定的文件夹身份（v1.6.6 起）。
     * 本地自增/随机 id 只在单台设备内有效；改名后名称不再相同，必须靠 uid 才能认出是同一个文件夹。
     * 旧数据 / 旧备份为空串时按 id 归一，合并时取确定性最小值让两端收敛。
     */
    val uid: String = "",
    /** 合并过的其它设备 uid 别名（逗号分隔）：部分同步过的设备改名时仍能凭旧 uid 认回同一文件夹。 */
    val uidAliases: String = "",
    /** 文件夹最近一次变更（改名/排序/删除）时间；合并时据此决定采用哪一端的名称与顺序。 */
    val updatedAt: Long = 0L,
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
    /**
     * 本次放行的运行令牌（v1.6.7 起）。
     * 调度器每次派发写入新令牌并随 WorkManager inputData 下发；Worker 启动/写进度/收尾都校验令牌，
     * 防止网络恢复后 WorkManager 自动恢复的旧任务（已失败/已被替换）继续下载造成并发超限。
     */
    val runToken: String = "",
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
