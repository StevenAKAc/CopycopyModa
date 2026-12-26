package com.purecopy.reader.core.backup

import com.purecopy.reader.core.database.BookshelfEntity
import com.purecopy.reader.core.database.BookshelfFolderEntity
import com.purecopy.reader.core.database.ReadingHistoryEntity
import com.purecopy.reader.core.database.ReadingSessionEntity
import kotlinx.serialization.Serializable

/**
 * 单本书的备份信息（schema v4 起）。
 *
 * 导出时以「sourceId|contentType|pathWord」作为唯一主键放进 [PureCopyBackupPayload.works]，
 * 标题/封面只在作品上存一份；书架状态、历史、阅读会话依次挂在这个主键下面，
 * 不再让每一条会话都重复书名、封面、路径等书籍信息。
 */
@Serializable
data class BackupWork(
    val title: String = "",
    val cover: String = "",
    val shelf: BackupShelfState? = null,
    val history: BackupHistoryState? = null,
    val sessions: List<BackupSessionState> = emptyList(),
)

/** 书架条目的可变字段（作品身份在 map key / 顶层字段里，不重复存）。 */
@Serializable
data class BackupShelfState(
    val uuid: String = "",
    val authors: String = "",
    val folderId: String = "",
    val lastReadChapterId: String = "",
    val lastReadChapterName: String = "",
    val lastReadPosition: Int = 0,
    val remoteLatestChapterId: String = "",
    val remoteLatestChapterName: String = "",
    val hasUpdate: Boolean = false,
    val addedAt: Long = 0L,
    val updatedAt: Long = 0L,
    val lastReadAt: Long = 0L,
    val deletedAt: Long = 0L,
)

/** 阅读历史可变字段；首次/上次时间与累计时长由 sessions 聚合，不在这里冗余存。 */
@Serializable
data class BackupHistoryState(
    val chapterId: String = "",
    val chapterName: String = "",
    val position: Int = 0,
    val readAt: Long = 0L,
    val deletedAt: Long = 0L,
)

/** 一条阅读会话：只保留时长事实，书籍信息从父级 [BackupWork] 继承。 */
@Serializable
data class BackupSessionState(
    val startedAt: Long,
    val endedAt: Long = 0L,
    val durationMillis: Long,
)

/**
 * 备份文件主体。
 *
 * - v4（当前）：[works] 以书籍唯一主键聚合，`bookshelf/history/readingSessions` 不再写出；
 * - v1–v3（兼容读取）：旧文件仍是三个平铺数组，也兼容读取；
 * - 新文件写出时 legacy 字段为默认空数组，仅用于同一反序列化类的向后兼容。
 */
@Serializable
data class PureCopyBackupPayload(
    val schemaVersion: Int = 4,
    val exportedAt: Long = System.currentTimeMillis(),
    val preferences: BackupPreferencesSnapshot = BackupPreferencesSnapshot(),
    /** 文件夹结构（v2 起），与作品分离、避免重复。 */
    val folders: List<BookshelfFolderEntity> = emptyList(),
    /** v4：key = "sourceId|contentType|pathWord" */
    val works: Map<String, BackupWork> = emptyMap(),
    // ---- v1–v3 兼容字段（新导出为空） ----
    val bookshelf: List<BookshelfEntity> = emptyList(),
    val history: List<ReadingHistoryEntity> = emptyList(),
    val readingSessions: List<ReadingSessionEntity> = emptyList(),
)

internal data class ExpandedBackup(
    val shelf: List<BookshelfEntity>,
    val history: List<ReadingHistoryEntity>,
    val sessions: List<ReadingSessionEntity>,
)

/** v4 主键聚合结构与旧平铺结构的双向转换（纯逻辑，便于单测）。 */
internal object BackupSnapshotCodec {

    const val SCHEMA_V4 = 4
    private const val KEY_SEP = "|"

    fun workKey(sourceId: String, contentType: String, pathWord: String): String =
        "$sourceId$KEY_SEP$contentType$KEY_SEP$pathWord"

    /** 把数据库三张表聚合成「一本书一条记录」的结构。 */
    fun buildWorks(
        shelf: List<BookshelfEntity>,
        history: List<ReadingHistoryEntity>,
        sessions: List<ReadingSessionEntity>,
    ): Map<String, BackupWork> {
        class Acc(
            var title: String = "",
            var cover: String = "",
            var shelf: BackupShelfState? = null,
            var history: BackupHistoryState? = null,
            val sessionByStart: LinkedHashMap<Long, BackupSessionState> = LinkedHashMap(),
        )

        val map = LinkedHashMap<String, Acc>()
        fun acc(sourceId: String, contentType: String, pathWord: String): Acc {
            val key = workKey(sourceId, contentType, pathWord)
            return map.getOrPut(key) { Acc() }
        }
        fun fillMeta(target: Acc, title: String, cover: String) {
            if (target.title.isBlank() && title.isNotBlank()) target.title = title
            if (target.cover.isBlank() && cover.isNotBlank()) target.cover = cover
        }

        shelf.forEach { s ->
            val a = acc(s.sourceId, s.contentType, s.pathWord)
            fillMeta(a, s.title, s.cover)
            a.shelf = BackupShelfState(
                uuid = s.uuid,
                authors = s.authors,
                folderId = s.folderId,
                lastReadChapterId = s.lastReadChapterId,
                lastReadChapterName = s.lastReadChapterName,
                lastReadPosition = s.lastReadPosition,
                remoteLatestChapterId = s.remoteLatestChapterId,
                remoteLatestChapterName = s.remoteLatestChapterName,
                hasUpdate = s.hasUpdate,
                addedAt = s.addedAt,
                updatedAt = s.updatedAt,
                lastReadAt = s.lastReadAt,
                deletedAt = s.deletedAt,
            )
        }
        history.forEach { h ->
            val a = acc(h.sourceId, h.contentType, h.pathWord)
            fillMeta(a, h.title, h.cover)
            a.history = BackupHistoryState(
                chapterId = h.chapterId,
                chapterName = h.chapterName,
                position = h.position,
                readAt = h.readAt,
                deletedAt = h.deletedAt,
            )
        }
        sessions.forEach { s ->
            val a = acc(s.sourceId, s.contentType, s.pathWord)
            fillMeta(a, s.title, s.cover)
            val next = BackupSessionState(
                startedAt = s.startedAt,
                endedAt = s.endedAt,
                durationMillis = s.durationMillis,
            )
            val old = a.sessionByStart[s.startedAt]
            // 同一开始时间重复记录（旧版本可能留下）：取结束更晚/时长更大的一条，避免文件里重复
            a.sessionByStart[s.startedAt] = if (old == null ||
                next.endedAt > old.endedAt ||
                (next.endedAt == old.endedAt && next.durationMillis >= old.durationMillis)
            ) next else old
        }

        val out = LinkedHashMap<String, BackupWork>()
        map.entries.sortedBy { it.key }.forEach { (key, a) ->
            out[key] = BackupWork(
                title = a.title,
                cover = a.cover,
                shelf = a.shelf,
                history = a.history,
                sessions = a.sessionByStart.values.sortedBy { it.startedAt },
            )
        }
        return out
    }

    /** 把备份内容展开回三张表的结构；v4 优先，旧的 v1–v3 直接沿用平铺数组。 */
    fun expand(payload: PureCopyBackupPayload): ExpandedBackup {
        if (payload.works.isEmpty()) {
            return ExpandedBackup(
                shelf = payload.bookshelf,
                history = payload.history,
                sessions = payload.readingSessions,
            )
        }
        val shelf = ArrayList<BookshelfEntity>()
        val history = ArrayList<ReadingHistoryEntity>()
        val sessions = ArrayList<ReadingSessionEntity>()
        payload.works.forEach { (key, work) ->
            val parts = key.split(KEY_SEP, limit = 3)
            if (parts.size < 3) throw IllegalArgumentException("备份文件包含无效的作品主键：$key")
            val sourceId = parts[0]
            val contentType = parts[1]
            val pathWord = parts[2]
            work.shelf?.let { s ->
                shelf += BookshelfEntity(
                    sourceId = sourceId,
                    contentType = contentType,
                    pathWord = pathWord,
                    uuid = s.uuid,
                    title = work.title,
                    cover = work.cover,
                    authors = s.authors,
                    lastReadChapterId = s.lastReadChapterId,
                    lastReadChapterName = s.lastReadChapterName,
                    lastReadPosition = s.lastReadPosition,
                    remoteLatestChapterId = s.remoteLatestChapterId,
                    remoteLatestChapterName = s.remoteLatestChapterName,
                    hasUpdate = s.hasUpdate,
                    addedAt = s.addedAt,
                    updatedAt = s.updatedAt,
                    folderId = s.folderId,
                    lastReadAt = s.lastReadAt,
                    deletedAt = s.deletedAt,
                )
            }
            work.history?.let { h ->
                history += ReadingHistoryEntity(
                    sourceId = sourceId,
                    contentType = contentType,
                    pathWord = pathWord,
                    title = work.title,
                    cover = work.cover,
                    chapterId = h.chapterId,
                    chapterName = h.chapterName,
                    position = h.position,
                    readAt = h.readAt,
                    deletedAt = h.deletedAt,
                )
            }
            work.sessions.forEach { s ->
                sessions += ReadingSessionEntity(
                    // 会话 ID 绝不复用旧设备的自增值：由本地数据库重新生成，避免跨设备主键冲突
                    id = 0L,
                    sourceId = sourceId,
                    contentType = contentType,
                    pathWord = pathWord,
                    title = work.title,
                    cover = work.cover,
                    startedAt = s.startedAt,
                    endedAt = s.endedAt,
                    durationMillis = s.durationMillis,
                )
            }
        }
        return ExpandedBackup(shelf, history, sessions)
    }
}
