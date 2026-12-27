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
    fun `迁移回归：远端新会话ID与本地冲突时不丢失且增量归零`() {
        // 旧设备自增 id 为 1、2；新设备本地已有 id=1 的另一条会话
        val local = listOf(
            session(t0, t0 + 30_000, 30_000, id = 1),
            session(t0 + day, t0 + day + 20_000, 20_000, id = 2),
        )
        val remote = listOf(
            // 同一 sid（应保留本地 id=1，但采用远端更长时长）
            session(t0, t0 + 60_000, 60_000, id = 1),
            // 新 sid，但旧设备 id 也正好是 2（与本地另一条撞号）——旧逻辑会整条丢掉
            session(t0 + 2 * day, t0 + 2 * day + 50_000, 50_000, id = 2),
            // 另一个新 sid，旧 id=1（与本地 id=1 撞号）
            session(t0 + 3 * day, t0 + 3 * day + 40_000, 40_000, id = 1),
        )
        val (merged, _) = SnapshotMerger.mergeSessions(local, remote)
        assertEquals(4, merged.size)
        // 同 sid 覆盖本地记录，保持本地 id
        val updated = merged.single { it.startedAt == t0 }
        assertEquals(1L, updated.id)
        assertEquals(60_000L, updated.durationMillis)
        // 两条远端新增会话 id 必须归零，交由目标数据库重新生成，不能与本地 id=1/2 冲突
        val added = merged.filter { it.startedAt >= t0 + 2 * day }
        assertEquals(2, added.size)
        assertTrue(added.all { it.id == 0L })
        assertEquals(listOf(50_000L, 40_000L), added.sortedBy { it.startedAt }.map { it.durationMillis })
        // 本地原有两条都保留
        assertTrue(merged.any { it.startedAt == t0 + day && it.id == 2L })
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

    @Test
    fun `文件夹改名后同步到已部分同步的设备：名称更新且书籍并集保留`() {
        // 本地（设备 B）已有同名文件夹旧名，uid 与远端一致
        val localFolder = BookshelfFolderEntity(
            id = "B", uid = "U1", contentType = "MANGA", name = "旧名",
            sortOrder = 1, createdAt = t0, updatedAt = t0,
        )
        // 远端（设备 A）把同一文件夹改名为「新名」并调整了顺序
        val remoteFolder = BookshelfFolderEntity(
            id = "A", uid = "U1", contentType = "MANGA", name = "新名",
            sortOrder = 3, createdAt = t0, updatedAt = t0 + 5_000,
        )
        val (folders, result) = SnapshotMerger.mergeFolders(listOf(localFolder), listOf(remoteFolder))
        val (remap, report) = result
        assertEquals(1, folders.size)
        val mergedFolder = folders.single()
        assertEquals("B", mergedFolder.id)
        assertEquals("新名", mergedFolder.name)
        assertEquals("U1", mergedFolder.uid)
        assertEquals(3, mergedFolder.sortOrder)
        assertEquals("B", remap["A"])
        assertEquals(1, report.foldersMerged)

        val localBook = BookshelfEntity(
            contentType = "MANGA", pathWord = "x", title = "x", cover = "",
            folderId = "B", updatedAt = t0,
        )
        val remoteBookSame = BookshelfEntity(
            contentType = "MANGA", pathWord = "x", title = "x", cover = "",
            folderId = "A", updatedAt = t0,
        )
        val remoteBookNew = BookshelfEntity(
            contentType = "MANGA", pathWord = "y", title = "y", cover = "",
            folderId = "A", updatedAt = t0,
        )
        val (merged, _) = SnapshotMerger.mergeBookshelf(
            local = listOf(localBook),
            remote = listOf(remoteBookSame, remoteBookNew),
            folderRemap = remap,
            validFolderIds = folders.filter { it.deletedAt == 0L }.map { it.id }.toSet(),
        )
        assertEquals(2, merged.size)
        assertTrue(merged.all { it.folderId == "B" })

        // 幂等：同一份远端再合并一次，不新增文件夹也不丢书
        val (againFolders, againResult) = SnapshotMerger.mergeFolders(folders, listOf(remoteFolder))
        assertEquals(1, againFolders.size)
        assertEquals("新名", againFolders.single().name)
        assertEquals("B", againResult.first["A"])
    }

    @Test
    fun `不同本地id但同名且uid不同的旧文件夹会统一uid并收敛`() {
        val localFolder = BookshelfFolderEntity(
            id = "folder_100", uid = "folder_100", contentType = "MANGA", name = "收藏",
            createdAt = t0, updatedAt = t0,
        )
        val remoteFolder = BookshelfFolderEntity(
            id = "folder_200", uid = "folder_200", contentType = "MANGA", name = "收藏",
            createdAt = t0, updatedAt = t0,
        )
        val (folders, result) = SnapshotMerger.mergeFolders(listOf(localFolder), listOf(remoteFolder))
        assertEquals(1, folders.size)
        assertEquals("folder_100", folders.single().id)
        assertEquals("folder_100", folders.single().uid)
        assertEquals("folder_100", result.first["folder_200"])

        // 之后远端改名：同一 uid 仍能匹配，改名能同步过来
        val renamedRemote = remoteFolder.copy(name = "我的收藏", updatedAt = t0 + 9_000)
        val (renamedFolders, _) = SnapshotMerger.mergeFolders(folders, listOf(renamedRemote))
        assertEquals(1, renamedFolders.size)
        assertEquals("我的收藏", renamedFolders.single().name)
    }

    @Test
    fun `旧备份无uid时按名称匹配并回填uid不会重复`() {
        val localFolder = BookshelfFolderEntity(
            id = "L", uid = "L", contentType = "MANGA", name = "旧夹",
            createdAt = t0, updatedAt = t0,
        )
        // 旧版本导出的文件夹：uid/updatedAt 为默认值
        val legacyRemote = BookshelfFolderEntity(
            id = "R", contentType = "MANGA", name = "旧夹", createdAt = t0,
        )
        val (folders, result) = SnapshotMerger.mergeFolders(listOf(localFolder), listOf(legacyRemote))
        assertEquals(1, folders.size)
        assertEquals("L", folders.single().id)
        assertEquals("L", folders.single().uid)
        assertEquals("L", result.first["R"])
    }
}
