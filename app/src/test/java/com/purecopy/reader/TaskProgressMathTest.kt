package com.purecopy.reader

import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.feature.download.TaskProgressMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** v1.6.4：下载通知的总进度与主活跃作品选择。 */
class TaskProgressMathTest {

    private fun task(
        chapterId: String,
        status: String,
        createdAt: Long = chapterId.toLongOrNull() ?: 0L,
        downloaded: Int = 0,
        total: Int = 0,
        statusUpdatedAt: Long = createdAt,
    ) = DownloadTaskEntity(
        taskId = "src:MANGA:work:$chapterId",
        contentType = "MANGA",
        pathWord = "work",
        workTitle = "作品",
        cover = "",
        chapterId = chapterId,
        chapterName = "第${chapterId}话",
        status = status,
        downloadedCount = downloaded,
        totalCount = total,
        createdAt = createdAt,
        updatedAt = statusUpdatedAt,
    )

    @Test
    fun `总进度把正在下载的话按页数折算`() {
        val tasks = listOf(
            task("1", "COMPLETED", createdAt = 1, downloaded = 20, total = 20),
            task("2", "DOWNLOADING", createdAt = 2, downloaded = 5, total = 20),
            task("3", "QUEUED", createdAt = 3),
            task("4", "QUEUED", createdAt = 4),
        )
        val p = TaskProgressMath.progressOf(tasks)
        // 1 + 0.25 = 1.25 / 4 = 31.25% -> 31
        assertEquals(31, p.percent)
        assertEquals(1, p.completedChapters)
        assertEquals(4, p.totalChapters)
        assertEquals("第2话", p.currentChapterName)
        assertEquals("5/20", p.currentChapterDetail)
    }

    @Test
    fun `没有总页数时只算已完成整话`() {
        val tasks = listOf(
            task("1", "COMPLETED", createdAt = 1, downloaded = 10, total = 10),
            task("2", "DOWNLOADING", createdAt = 2),
        )
        val p = TaskProgressMath.progressOf(tasks)
        assertEquals(50, p.percent)
        assertNull(p.currentChapterDetail)
    }

    @Test
    fun `多本同时活跃时优先展示最早开始下载的那本`() {
        fun t(chapter: String, status: String, createdAt: Long) =
            task(chapter, status, createdAt = createdAt)
        val a = listOf(t("1", "QUEUED", 10))
        val b = listOf(t("2", "DOWNLOADING", 20))
        val c = listOf(t("3", "DOWNLOADING", 5))
        val primary = TaskProgressMath.primaryActiveGroup(mapOf("a" to a, "b" to b, "c" to c))
        assertEquals("c", primary?.key)
    }

    @Test
    fun `没有下载中的组时退回最早排队的组`() {
        val a = listOf(task("1", "QUEUED", createdAt = 30))
        val b = listOf(task("2", "QUEUED", createdAt = 10))
        val primary = TaskProgressMath.primaryActiveGroup(mapOf("a" to a, "b" to b))
        assertEquals("b", primary?.key)
    }
}
