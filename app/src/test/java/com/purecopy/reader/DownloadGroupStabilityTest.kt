package com.purecopy.reader

import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.feature.download.DownloadGroupState
import com.purecopy.reader.feature.download.DownloadListQuery
import com.purecopy.reader.feature.download.DownloadScheduler
import com.purecopy.reader.feature.download.DownloadSort
import com.purecopy.reader.feature.download.DownloadWorkGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 同时下载两部作品时，进度刷新不能改变作品排序/空间缓存签名，
 * 否则列表与墨水屏分页会随着每次进度落库反复横跳；每话完成后签名必须变化以刷新占用。
 */
class DownloadGroupStabilityTest {

    private fun task(
        id: String,
        status: String = DownloadScheduler.STATUS_DOWNLOADING,
        created: Long = 1_000L,
        updated: Long = 2_000L,
        downloaded: Int = 0,
        total: Int = 10,
        dir: String = "/downloads/work/$id",
    ) = DownloadTaskEntity(
        taskId = id,
        contentType = "MANGA",
        pathWord = "work",
        workTitle = "Work",
        cover = "",
        chapterId = id,
        chapterName = id,
        status = status,
        downloadedCount = downloaded,
        totalCount = total,
        localDir = dir,
        createdAt = created,
        updatedAt = updated,
    )

    @Test
    fun latestAtIgnoresProgressTimestampBumps() {
        // 两部作品入队时间不同；进度刷新不断把 updatedAt 往前推
        val a = task("a1", created = 100L, updated = 900L)
        val b = task("b1", created = 200L, updated = 350L)
        assertEquals(100L, DownloadGroupState.latestAt(listOf(a)))
        assertEquals(200L, DownloadGroupState.latestAt(listOf(b)))
        // b 进度更新时间无论怎么变，排序戳始终是入队时间
        assertEquals(200L, DownloadGroupState.latestAt(listOf(b.copy(updatedAt = 9_999L))))
        // 即使 a 的进度比 b 新，也不会反超 b
        val latestA = DownloadGroupState.latestAt(listOf(a.copy(updatedAt = 50_000L)))
        val latestB = DownloadGroupState.latestAt(listOf(b.copy(updatedAt = 1_000L)))
        assertEquals(100L, latestA)
        assertEquals(200L, latestB)
    }

    @Test
    fun recentSortOrderDoesNotFlipWhenBothWorksReportProgress() {
        fun group(key: String, created: Long, updated: Long) = DownloadWorkGroup(
            key = key,
            title = key,
            contentLabel = "漫画",
            contentType = ContentType.MANGA,
            pathWord = key,
            tasks = listOf(task("$key-1", created = created, updated = updated)),
            completedCount = 0,
            failedCount = 0,
            sizeBytes = 0L,
            latestAt = DownloadGroupState.latestAt(listOf(task("$key-1", created = created, updated = updated))),
        )
        val workA = group("A", created = 100L, updated = 500L)
        val workB = group("B", created = 200L, updated = 400L)
        val order1 = DownloadListQuery.filterAndSort(listOf(workA, workB), "", null, DownloadSort.RECENT)
            .map { it.key }
        // A / B 各自再推进度（updatedAt 变大），排序仍然只按入队时间，不要互相顶位
        val workA2 = workA.copy(latestAt = DownloadGroupState.latestAt(
            listOf(task("A-1", created = 100L, updated = 9_000L)),
        ))
        val workB2 = workB.copy(latestAt = DownloadGroupState.latestAt(
            listOf(task("B-1", created = 200L, updated = 9_500L)),
        ))
        val order2 = DownloadListQuery.filterAndSort(listOf(workA2, workB2), "", null, DownloadSort.RECENT)
            .map { it.key }
        assertEquals(listOf("B", "A"), order1)
        assertEquals(order1, order2)
    }

    @Test
    fun sizeSignatureStableDuringProgressUpdates() {
        val active = task("c1", downloaded = 3, updated = 1_500L)
        val progressed = active.copy(downloadedCount = 8, updatedAt = 9_000L)
        assertEquals(
            DownloadGroupState.sizeSignature(listOf(active)),
            DownloadGroupState.sizeSignature(listOf(progressed)),
        )
        // 状态/完成时间/任务集合/目录变化必须触发刷新
        val completed = progressed.copy(status = DownloadScheduler.STATUS_COMPLETED, updatedAt = 10_000L)
        assertNotEquals(
            DownloadGroupState.sizeSignature(listOf(progressed)),
            DownloadGroupState.sizeSignature(listOf(completed)),
        )
        assertNotEquals(
            DownloadGroupState.sizeSignature(listOf(completed)),
            DownloadGroupState.sizeSignature(listOf(completed, task("c2"))),
        )
        assertNotEquals(
            DownloadGroupState.sizeSignature(listOf(completed)),
            DownloadGroupState.sizeSignature(listOf(completed.copy(localDir = "/downloads/work/other"))),
        )
    }

    @Test
    fun dirSizeStampTracksTaskStateTimestamp() {
        val active = task("d1", downloaded = 4, updated = 3_000L)
        assertEquals(active.updatedAt, DownloadGroupState.dirSizeStamp(active))
        val completed = active.copy(status = DownloadScheduler.STATUS_COMPLETED, updatedAt = 12_000L)
        assertEquals(12_000L, DownloadGroupState.dirSizeStamp(completed))
        // 取消后 updatedAt 会更新：目录已删/清空，必须换戳重扫，不能命中取消前的旧缓存
        val cancelled = active.copy(status = DownloadScheduler.STATUS_PAUSED, downloadedCount = 0, updatedAt = 13_000L)
        assertEquals(13_000L, DownloadGroupState.dirSizeStamp(cancelled))
    }
}
