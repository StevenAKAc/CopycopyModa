package com.purecopy.reader

import com.purecopy.reader.core.backup.SnapshotMerger
import com.purecopy.reader.core.database.BookshelfEntity
import com.purecopy.reader.core.database.BookshelfFolderEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.6.7 书架同步合并规则：
 * - 共有书籍及其文件夹归属以云端为基准全覆盖（不再被本地较新的阅读时间挡住）；
 * - 本地/云端新增文件夹与书籍取并集，文件夹重复/改名身份收敛；
 * - 归属无法解析（已删/悬空/类型不符）的书归入未分组，绝不丢书；
 * - 旧词库写入的书名在合并时修复。
 */
class BookshelfSyncMergeTest {

    private val t0 = 1_766_000_000_000L

    private fun folder(
        id: String,
        name: String,
        type: String = "MANGA",
        uid: String = id,
        aliases: String = "",
        sort: Int = 0,
        createdAt: Long = t0,
        updatedAt: Long = t0,
        deletedAt: Long = 0L,
    ) = BookshelfFolderEntity(
        id = id,
        name = name,
        contentType = type,
        sortOrder = sort,
        createdAt = createdAt,
        deletedAt = deletedAt,
        uid = uid,
        uidAliases = aliases,
        updatedAt = updatedAt,
    )

    private fun book(
        word: String,
        title: String = "书-$word",
        type: String = "MANGA",
        folderId: String = "",
        updatedAt: Long = t0,
        lastReadAt: Long = updatedAt,
        lastReadChapterName: String = "",
        deletedAt: Long = 0L,
    ) = BookshelfEntity(
        contentType = type,
        pathWord = word,
        title = title,
        cover = "",
        folderId = folderId,
        updatedAt = updatedAt,
        lastReadAt = lastReadAt,
        lastReadChapterName = lastReadChapterName,
        deletedAt = deletedAt,
    )

    private fun merge(
        localFolders: List<BookshelfFolderEntity>,
        remoteFolders: List<BookshelfFolderEntity>,
        localBooks: List<BookshelfEntity>,
        remoteBooks: List<BookshelfEntity>,
    ) = SnapshotMerger.mergeBookshelfState(localFolders, remoteFolders, localBooks, remoteBooks)

    @Test
    fun `共读书籍以云端文件夹与名称为基准_本地更新进度不挡文件夹同步`() {
        // 同一文件夹（uid 相同）：本地后来调整过排序导致 updatedAt 很新，名称仍是旧名；
        // 云端已改名/改排序，且云端把共读书籍放在该文件夹，本地书还挂在旧归属上但本地阅读进度更新。
        val localFolder = folder(
            id = "L", name = "旧名", uid = "U1", sort = 1,
            updatedAt = t0 + 99_000,
        )
        val cloudFolder = folder(
            id = "R", name = "云端名", uid = "U1", sort = 7,
            updatedAt = t0,
        )
        val localBook = book(
            "a", folderId = "L", updatedAt = t0 + 50_000,
            lastReadAt = t0 + 50_000, lastReadChapterName = "第10话",
        )
        val cloudBook = book(
            "a", folderId = "R", updatedAt = t0,
            lastReadAt = t0, lastReadChapterName = "第1话",
        )

        val result = merge(listOf(localFolder), listOf(cloudFolder), listOf(localBook), listOf(cloudBook))

        val f = result.folders.single()
        assertEquals("L", f.id)
        assertEquals("云端名", f.name)
        assertEquals(7, f.sortOrder)

        val b = result.books.single()
        // 归属跟随云端（重映射到本地规范文件夹 id）
        assertEquals("L", b.folderId)
        // 内容字段仍保留较新的本地进度，避免被旧云备份拉回
        assertEquals("第10话", b.lastReadChapterName)
        assertEquals(0, result.report.booksUpdated)
    }

    @Test
    fun `共有书籍在云端被移回未分组时本地归属让位`() {
        val localFolder = folder("L", "夹")
        val localBook = book("a", folderId = "L", updatedAt = t0 + 10_000)
        val cloudBook = book("a", folderId = "", updatedAt = t0)
        val result = merge(listOf(localFolder), emptyList(), listOf(localBook), listOf(cloudBook))
        assertEquals("", result.books.single().folderId)
        assertEquals("L", result.folders.single().id)
    }

    @Test
    fun `云端新增文件夹与书籍本地新增书籍取并集且无法归属的归入未分组`() {
        val localFolder = folder("L", "本地夹")
        val cloudFolder = folder("R", "云端夹")
        val localNew = book("local", folderId = "L")
        val cloudNew = book("cloud", folderId = "R")
        val cloudLost = book("lost", folderId = "folder_missing")
        val localLost = book("local_lost", folderId = "deleted_local")

        val result = merge(
            localFolders = listOf(localFolder),
            remoteFolders = listOf(cloudFolder),
            localBooks = listOf(localNew, localLost),
            remoteBooks = listOf(cloudNew, cloudLost),
        )

        val byWord = result.books.associateBy { it.pathWord }
        assertEquals(setOf("local", "local_lost", "cloud", "lost"), byWord.keys)
        assertEquals("L", byWord.getValue("local").folderId)
        assertEquals("R", byWord.getValue("cloud").folderId)
        assertEquals("", byWord.getValue("lost").folderId)
        assertEquals("", byWord.getValue("local_lost").folderId)
        assertEquals(setOf("L", "R"), result.folders.filter { it.deletedAt == 0L }.map { it.id }.toSet())
        assertEquals(2, result.report.booksAdded)
    }

    @Test
    fun `同类型同名但不同身份文件夹合并_双方书籍并入同一文件夹`() {
        val localFolder = folder("A", "收藏", uid = "folder_100")
        val cloudFolder = folder("B", "收藏", uid = "folder_200")
        val a = book("a", folderId = "A")
        val b = book("b", folderId = "B")

        val result = merge(listOf(localFolder), listOf(cloudFolder), listOf(a), listOf(b))

        val f = result.folders.single()
        assertEquals("A", f.id)
        assertEquals("收藏", f.name)
        assertEquals("folder_100", f.uid)
        assertEquals(2, result.books.size)
        assertTrue(result.books.all { it.folderId == "A" })
    }

    @Test
    fun `本地重复文件夹先归并_书籍归属与云端文件夹都收敛到一个`() {
        val dupA = folder("A", "重复", uid = "U1", updatedAt = t0)
        val dupB = folder("B", "重复", uid = "U1", updatedAt = t0)
        val cloud = folder("C", "云端名", uid = "U1", updatedAt = t0)
        val bookA = book("a", folderId = "A")
        val bookB = book("b", folderId = "B")

        val result = merge(listOf(dupA, dupB), listOf(cloud), listOf(bookA, bookB), emptyList())

        val active = result.folders.filter { it.deletedAt == 0L }
        assertEquals(1, active.size)
        val canonical = active.single()
        assertEquals("云端名", canonical.name)
        assertTrue(canonical.id == "A" || canonical.id == "B")
        assertTrue(result.books.all { it.folderId == canonical.id })
    }

    @Test
    fun `云端墓碑按身份删除文件夹_其中书籍归入未分组且不丢失`() {
        val localFolder = folder("L", "将删除", uid = "U1")
        val deletedCloud = folder("R", "将删除", uid = "U1", deletedAt = t0 + 100, updatedAt = t0 + 100)
        val localBook = book("a", folderId = "L")

        val result = merge(listOf(localFolder), listOf(deletedCloud), listOf(localBook), emptyList())

        assertTrue(result.folders.none { it.deletedAt == 0L })
        assertEquals("", result.books.single().folderId)
    }

    @Test
    fun `云端删除同名文件夹不会误删身份不同的本地新文件夹`() {
        val localActive = folder("L1", "同名", uid = "U1")
        val cloudTombstone = folder("R", "同名", uid = "U2", deletedAt = t0 + 100, updatedAt = t0 + 100)

        val result = merge(listOf(localActive), listOf(cloudTombstone), emptyList(), emptyList())

        val active = result.folders.filter { it.deletedAt == 0L }
        assertEquals(listOf("L1"), active.map { it.id })
        assertTrue(result.folders.any { it.deletedAt > 0L })
    }

    @Test
    fun `云端重建与本地墓碑同名的文件夹_新建活动夹并归位书籍`() {
        val localTombstone = folder("L", "重建", uid = "U1", deletedAt = t0, updatedAt = t0)
        val cloudActive = folder("R", "重建", uid = "U2")
        val cloudBook = book("a", folderId = "R")

        val result = merge(listOf(localTombstone), listOf(cloudActive), emptyList(), listOf(cloudBook))

        val active = result.folders.filter { it.deletedAt == 0L }
        assertEquals(1, active.size)
        assertEquals("重建", active.single().name)
        assertEquals(active.single().id, result.books.single().folderId)
    }

    @Test
    fun `跨类型文件夹不合并_类型不符的归属归入未分组`() {
        val mangaFolder = folder("M", "同名", type = "MANGA")
        val novelFolder = folder("N", "同名", type = "NOVEL")
        val novelBook = book("n", type = "NOVEL", folderId = "M")

        val result = merge(
            localFolders = listOf(mangaFolder, novelFolder),
            remoteFolders = emptyList(),
            localBooks = listOf(novelBook),
            remoteBooks = emptyList(),
        )
        assertEquals(2, result.folders.size)
        assertEquals("", result.books.single().folderId)
    }

    @Test
    fun `合并时修复旧词库写入的书名`() {
        val localBook = book("a", title = "显着作品")
        val cloudBook = book("a", title = "着称之作", updatedAt = t0 + 1000)
        val cloudOnly = book("b", title = "计画通")
        val result = merge(emptyList(), emptyList(), listOf(localBook), listOf(cloudBook, cloudOnly))
        val byWord = result.books.associateBy { it.pathWord }
        assertEquals("著称之作", byWord.getValue("a").title)
        assertEquals("计划通", byWord.getValue("b").title)
    }

    @Test
    fun `同一份云端重复合并幂等不重复新增或改动`() {
        val cloudFolder = folder("R", "云端夹")
        val cloudBook = book("a", folderId = "R")
        val first = merge(emptyList(), listOf(cloudFolder), emptyList(), listOf(cloudBook))
        val second = merge(
            first.folders, listOf(cloudFolder),
            first.books, listOf(cloudBook),
        )
        assertEquals(first.folders.map { it.id to it.name }, second.folders.map { it.id to it.name })
        assertEquals(
            first.books.map { Triple(it.pathWord, it.folderId, it.title) },
            second.books.map { Triple(it.pathWord, it.folderId, it.title) },
        )
        assertEquals(0, second.report.booksAdded)
        assertEquals(0, second.report.booksUpdated)
        assertEquals(0, second.report.foldersAdded)
    }

    @Test
    fun `本地墓碑不因云端旧数据复活_云端更新可复活`() {
        val localDeleted = book("a", deletedAt = t0 + 10_000, updatedAt = t0 + 10_000)
        val cloudOld = book("a", updatedAt = t0)
        val kept = merge(emptyList(), emptyList(), listOf(localDeleted), listOf(cloudOld))
        assertTrue(kept.books.single().deletedAt > 0L)

        val cloudNew = book("a", folderId = "", updatedAt = t0 + 20_000, lastReadAt = t0 + 20_000)
        val revived = merge(emptyList(), emptyList(), listOf(localDeleted), listOf(cloudNew))
        assertEquals(0L, revived.books.single().deletedAt)
    }
}
