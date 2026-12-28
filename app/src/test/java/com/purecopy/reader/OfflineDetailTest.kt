package com.purecopy.reader

import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.feature.detail.OfflineDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 完全离线时详情页可由已下载任务回退出可读章节与最小详情。 */
class OfflineDetailTest {

    private fun task(
        chapterId: String,
        name: String,
        status: String = "COMPLETED",
        createdAt: Long,
        pathWord: String = "work",
    ) = DownloadTaskEntity(
        taskId = "copymanga:MANGA:$pathWord:$chapterId",
        contentType = "MANGA",
        pathWord = pathWord,
        workTitle = "离线作品",
        cover = "https://example.invalid/cover.jpg",
        chapterId = chapterId,
        chapterName = name,
        status = status,
        localDir = "/data/local/tmp/$chapterId",
        createdAt = createdAt,
    )

    @Test
    fun `只取已完成章节并按入队顺序生成目录`() {
        val snapshot = OfflineDetail.build(
            ContentType.MANGA,
            "work",
            listOf(
                task("c2", "第2话", createdAt = 200),
                task("c1", "第1话", createdAt = 100),
                task("c3", "下载中", status = "DOWNLOADING", createdAt = 300),
                task("c4", "别的作品", createdAt = 400, pathWord = "other"),
            ),
        )
        requireNotNull(snapshot)
        assertEquals(listOf("c1", "c2"), snapshot.chapters.map { it.id })
        assertEquals(listOf("第1话", "第2话"), snapshot.chapters.map { it.name })
        assertEquals("离线作品", snapshot.detail.title)
        assertEquals("work", snapshot.detail.pathWord)
        assertEquals("c2", snapshot.detail.lastChapterId)
    }

    @Test
    fun `没有任何已完成下载时返回空不伪造详情`() {
        assertNull(OfflineDetail.build(ContentType.MANGA, "work", emptyList()))
        assertNull(
            OfflineDetail.build(
                ContentType.MANGA,
                "work",
                listOf(task("c1", "第1话", status = "FAILED", createdAt = 100)),
            ),
        )
    }
}
