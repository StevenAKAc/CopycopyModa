package com.purecopy.reader

import com.purecopy.reader.core.database.BookshelfEntity
import com.purecopy.reader.core.database.BookshelfFolderEntity
import com.purecopy.reader.core.database.FolderMaintenance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 书架文件夹手动排序与孤儿归属自愈的纯逻辑回归。 */
class FolderMaintenanceTest {

    private val t0 = 1_766_000_000_000L

    private fun folder(id: String, order: Int, created: Long = t0) = BookshelfFolderEntity(
        id = id, name = id, contentType = "MANGA", sortOrder = order, createdAt = created,
    )

    private fun book(path: String, folderId: String) = BookshelfEntity(
        contentType = "MANGA", pathWord = path, title = path, cover = "", folderId = folderId,
    )

    @Test
    fun `左移与右移会交换相邻位置并归一化顺序`() {
        val folders = listOf(folder("a", 0), folder("b", 1), folder("c", 2))
        val left = FolderMaintenance.move(folders, "b", -1)
        assertEquals(listOf("b", "a", "c"), left.map { it.id })
        assertEquals(listOf(0, 1, 2), left.map { it.sortOrder })

        val right = FolderMaintenance.move(folders, "b", +1)
        assertEquals(listOf("a", "c", "b"), right.map { it.id })
        assertEquals(listOf(0, 1, 2), right.map { it.sortOrder })
    }

    @Test
    fun `位于两端时移动为无操作`() {
        val folders = listOf(folder("a", 0), folder("b", 1))
        assertEquals(listOf("a", "b"), FolderMaintenance.move(folders, "a", -1).map { it.id })
        assertEquals(listOf("a", "b"), FolderMaintenance.move(folders, "b", +1).map { it.id })
        assertEquals(listOf("a", "b"), FolderMaintenance.move(folders, "不存在", -1).map { it.id })
    }

    @Test
    fun `旧数据sortOrder全为0时按创建时间归一化并可移动`() {
        val folders = listOf(
            folder("b", 0, created = t0 + 1),
            folder("a", 0, created = t0),
            folder("c", 0, created = t0 + 2),
        )
        val moved = FolderMaintenance.move(folders, "c", -1)
        assertEquals(listOf("a", "c", "b"), moved.map { it.id })
        assertEquals(listOf(0, 1, 2), moved.map { it.sortOrder })
    }

    @Test
    fun `只识别指向不存在或已删除文件夹的孤儿书`() {
        val books = listOf(
            book("ok", "F1"),
            book("root", ""),
            book("orphan", "deleted-folder"),
        )
        val orphans = FolderMaintenance.orphans(books, setOf("F1"))
        assertEquals(1, orphans.size)
        assertEquals("orphan", orphans.single().pathWord)
        assertTrue(FolderMaintenance.orphans(books, setOf("F1", "deleted-folder")).isEmpty())
    }
}
