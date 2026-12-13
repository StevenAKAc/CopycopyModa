package com.purecopy.reader

import com.purecopy.reader.core.backup.SnapshotMerger
import com.purecopy.reader.core.database.BookshelfEntity
import com.purecopy.reader.core.database.BookshelfFolderEntity
import com.purecopy.reader.core.database.ReadingHistoryEntity
import com.purecopy.reader.core.database.ReadingSessionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 合并的不变量：不翻倍、不丢、旧数据不覆盖新数据、文件夹跨设备合并。 */
class SnapshotMergerTest {

    private val day = 24L * 3600 * 1000
    private val t0 = 1_766_000_000_000L

    private fun session(start: Long, end: Long, duration: Long, id: Long = 0) = ReadingSessionEntity(
        id = id,
        contentType = "MANGA",
        pathWord = "work",
        startedAt = start,
        endedAt = end,
        durationMillis = duration,
    )

    @Test
    fun `同一份备份导入两次时长不翻倍`() {
        val remote = listOf(session(t0, t0 + 60_000, 60_000))
        val (first, report1) = SnapshotMerger.mergeSessions(emptyList(), remote)
        val (second, _) = SnapshotMerger.mergeSessions(first, remote)
        assertEquals(1, first.size)
        assertEquals(1, second.size)
        assertEquals(60_000, first.sumOf { it.durationMillis })
        assertEquals(60_000, second.sumOf { it.durationMillis })
        assertEquals(0, report1.sessionsDeduped)
    }

    @Test
    fun `同一会话后来读了更久取大不相加`() {
        val local = listOf(session(t0, t0 + 60_000, 60_000, id = 7))
        val remote = listOf(session(t0, t0 + 600_000, 600_000))
        val (merged, report) = SnapshotMerger.mergeSessions(local, remote)
        assertEquals(1, merged.size)
        assertEquals(600_000, merged.first().durationMillis)
        assertEquals(7L, merged.first().id)
        assertEquals(1, report.sessionsDeduped)
    }

    @Test
    fun `重复导入是幂等的`() {
        val snapshot = listOf(session(t0, t0 + 60_000, 60_000), session(t0 + day, t0 + day + 30_000, 30_000))
        val (once, _) = SnapshotMerger.mergeSessions(emptyList(), snapshot)
        val (twice, _) = SnapshotMerger.mergeSessions(once, snapshot)
        assertEquals(once.map { it.durationMillis }, twice.map { it.durationMillis })
    }

    @Test
    fun `异常会话被丢弃且不污染统计`() {
        val bad = listOf(
            session(t0, t0 - 1000, 5000),                 // 结束早于开始
            session(System.currentTimeMillis() + 5 * day, 0, 1000), // 未来时间
            session(t0, t0 + 60_000, 0),                  // 零时长
        )
        val (merged, report) = SnapshotMerger.mergeSessions(emptyList(), bad)
        assertTrue(merged.isEmpty())
        assertEquals(3, report.sessionsDropped)
    }

    @Test
    fun `超长会话被夹到二十四小时`() {
        val s = session(t0, t0 + 3 * day, 3 * day)
        val (merged, _) = SnapshotMerger.mergeSessions(emptyList(), listOf(s))
        assertEquals(day, merged.single().durationMillis)
    }

    @Test
    fun `旧备份不会覆盖新的书架进度`() {
        fun book(updatedAt: Long, progress: String) = BookshelfEntity(
            contentType = "MANGA",
            pathWord = "work",
            title = "书",
            cover = "",
            updatedAt = updatedAt,
            lastReadAt = updatedAt,
            lastReadChapterName = progress,
        )
        val local = listOf(book(t0 + 10_000, "第10话"))
        val remote = listOf(book(t0, "第1话"))
        val (merged, report) = SnapshotMerger.mergeBookshelf(local, remote)
        assertEquals("第10话", merged.single().lastReadChapterName)
        assertEquals(0, report.booksUpdated)
    }

    @Test
    fun `更新的远端进度会被采用`() {
        fun book(updatedAt: Long, progress: String) = BookshelfEntity(
            contentType = "MANGA",
            pathWord = "work",
            title = "书",
            cover = "",
            updatedAt = updatedAt,
            lastReadAt = updatedAt,
            lastReadChapterName = progress,
        )
        val (merged, report) = SnapshotMerger.mergeBookshelf(
            listOf(book(t0, "第1话")),
            listOf(book(t0 + 10_000, "第10话")),
        )
        assertEquals("第10话", merged.single().lastReadChapterName)
        assertEquals(1, report.booksUpdated)
    }

    @Test
    fun `跨设备同名文件夹合并并重映射书`() {
        val localFolder = BookshelfFolderEntity(id = "A", contentType = "MANGA", name = "收藏")
        val remoteFolder = BookshelfFolderEntity(id = "B", contentType = "MANGA", name = "收藏")
        val (folders, result) = SnapshotMerger.mergeFolders(listOf(localFolder), listOf(remoteFolder))
        val (remap, report) = result
        assertEquals(1, folders.size)
        assertEquals("A", remap["B"])
        assertEquals(1, report.foldersMerged)

        val remoteBook = BookshelfEntity(
            contentType = "MANGA",
            pathWord = "x",
            title = "x",
            cover = "",
            folderId = "B",
            updatedAt = t0,
        )
        val (merged, _) = SnapshotMerger.mergeBookshelf(
            local = emptyList(),
            remote = listOf(remoteBook),
            folderRemap = remap,
            validFolderIds = folders.map { it.id }.toSet(),
        )
        assertEquals("A", merged.single().folderId)
    }

    @Test
    fun `悬空的文件夹引用会归位到根目录`() {
        val book = BookshelfEntity(
            contentType = "MANGA",
            pathWord = "x",
            title = "x",
            cover = "",
            folderId = "不存在",
            updatedAt = t0,
        )
        val (merged, _) = SnapshotMerger.mergeBookshelf(
            local = emptyList(),
            remote = listOf(book),
            folderRemap = emptyMap(),
            validFolderIds = emptySet(),
        )
        assertEquals("", merged.single().folderId)
    }

    @Test
    fun `删除之后旧备份不会把书复活`() {
        val deleted = BookshelfEntity(
            contentType = "MANGA",
            pathWord = "w",
            title = "书",
            cover = "",
            updatedAt = t0 + 10_000,
            lastReadAt = t0 + 10_000,
            deletedAt = t0 + 10_000,
        )
        val oldBackup = BookshelfEntity(
            contentType = "MANGA",
            pathWord = "w",
            title = "书",
            cover = "",
            updatedAt = t0,
            lastReadAt = t0,
        )
        val (merged, _) = SnapshotMerger.mergeBookshelf(listOf(deleted), listOf(oldBackup))
        assertTrue("墓碑应保留", merged.single().deletedAt > 0L)
    }

    @Test
    fun `删除之后在新设备重新加入会复活`() {
        val deleted = BookshelfEntity(
            contentType = "MANGA",
            pathWord = "w",
            title = "书",
            cover = "",
            updatedAt = t0,
            lastReadAt = t0,
            deletedAt = t0,
        )
        val readded = BookshelfEntity(
            contentType = "MANGA",
            pathWord = "w",
            title = "书",
            cover = "",
            updatedAt = t0 + 20_000,
            lastReadAt = t0 + 20_000,
        )
        val (merged, _) = SnapshotMerger.mergeBookshelf(listOf(deleted), listOf(readded))
        assertEquals(0L, merged.single().deletedAt)
    }

    @Test
    fun `历史按最近阅读时间取新`() {
        fun history(readAt: Long, chapter: String) = ReadingHistoryEntity(
            contentType = "MANGA",
            pathWord = "w",
            title = "t",
            cover = "",
            chapterId = "c",
            chapterName = chapter,
            readAt = readAt,
        )
        val (merged, _) = SnapshotMerger.mergeHistory(
            listOf(history(t0, "旧")),
            listOf(history(t0 + 5000, "新")),
        )
        assertEquals("新", merged.single().chapterName)
    }
}
