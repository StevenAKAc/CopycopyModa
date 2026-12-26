package com.purecopy.reader.core.time

import com.purecopy.reader.core.cache.DetailCache
import com.purecopy.reader.core.database.ReadingSessionDao
import com.purecopy.reader.core.database.ReadingSessionEntity
import com.purecopy.reader.domain.model.ContentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 阅读时长的**唯一写入口**。
 *
 * 之前阅读时长只写进详情缓存池（内存权重），历史、统计、导出各拿不到同一份数据。
 * 现在所有时长都以 `reading_sessions` 为准：阅读器退出时调用 [record]，
 * 历史页 / 统计页 / 导出 / 备份全部读这张表，不会再出现「两处数字对不上」。
 *
 * 约定：
 * - 单次不足 [MIN_SESSION_MILLIS]（10 秒）不记账，避免误点进阅读器把统计污染；
 * - 写入走进程级作用域，退出阅读器时 ViewModel 被回收也不影响落库；
 * - 时长用 `SystemClock.elapsedRealtime()` 差值（调用方传入），不受系统时间调整影响；
 * - 时间戳用墙钟，便于按自然日做热力图。
 */
@Singleton
class ReadingTimeTracker @Inject constructor(
    private val sessionDao: ReadingSessionDao,
    private val detailCache: DetailCache,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * @param millis 本次阅读时长（毫秒，调用方用 elapsedRealtime 差值计算）
     * @param endedAt 结束时刻（墙钟），开始时刻由 endedAt - millis 推出
     */
    fun record(
        type: ContentType,
        pathWord: String,
        title: String,
        cover: String,
        millis: Long,
        endedAt: Long = System.currentTimeMillis(),
    ) {
        if (millis < MIN_SESSION_MILLIS || pathWord.isBlank()) return
        scope.launch {
            runCatching {
                sessionDao.insert(
                    ReadingSessionEntity(
                        contentType = type.name,
                        pathWord = pathWord,
                        title = title,
                        cover = cover,
                        startedAt = endedAt - millis,
                        endedAt = endedAt,
                        durationMillis = millis,
                    ),
                )
                // 详情缓存池的淘汰权重仍然按「真读时长」算，和会话表共用同一份输入
                detailCache.recordReadSession(type, pathWord, millis)
            }
        }
    }

    /** 批量写入既有事实（跳过阈值判断）；跨设备导入必须丢弃旧自增 id，交由本地数据库重分配。 */
    fun importSessions(sessions: List<ReadingSessionEntity>) {
        if (sessions.isEmpty()) return
        scope.launch {
            runCatching { sessionDao.insertAll(sessions.map { it.copy(id = 0L) }) }
        }
    }

    companion object {
        /** 单次阅读不足 10 秒不记账（误触、翻两页就退出） */
        const val MIN_SESSION_MILLIS = 10_000L
    }
}
