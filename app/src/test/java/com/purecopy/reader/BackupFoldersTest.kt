package com.purecopy.reader

import com.purecopy.reader.core.backup.BackupManager
import com.purecopy.reader.core.backup.PureCopyBackupPayload
import com.purecopy.reader.core.database.BookshelfEntity
import com.purecopy.reader.core.database.BookshelfFolderEntity
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 备份必须连带书架文件夹结构，否则恢复后书会指向不存在的文件夹。
 */
class BackupFoldersTest {

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun book(title: String, folderId: String) = BookshelfEntity(
        contentType = "MANGA",
        pathWord = title,
        title = title,
        cover = "",
        folderId = folderId,
    )

    private fun folder(id: String, name: String, type: String = "MANGA") =
        BookshelfFolderEntity(id = id, name = name, contentType = type)

    @Test
    fun foldersAreSerialisedAndParsedBack() {
        val payload = PureCopyBackupPayload(
            schemaVersion = 2,
            bookshelf = listOf(book("A", "folder_1")),
            folders = listOf(folder("folder_1", "在看"), folder("folder_2", "弃坑")),
        )
        val text = json.encodeToString(PureCopyBackupPayload.serializer(), payload)
        assertTrue(text.contains("folder_1"))
        assertTrue(text.contains("在看"))

        val restored = json.decodeFromString(PureCopyBackupPayload.serializer(), text)
        assertEquals(2, restored.folders.size)
        assertEquals("folder_1", restored.bookshelf.first().folderId)
    }

    @Test
    fun legacyBackupWithoutFoldersStillDecodes() {
        // v1 的备份没有 folders 字段，必须照样能读
        val legacy = """{"schemaVersion":1,"exportedAt":1,"bookshelf":[],"history":[],"preferences":{}}"""
        val restored = json.decodeFromString(PureCopyBackupPayload.serializer(), legacy)
        assertEquals(1, restored.schemaVersion)
        assertTrue(restored.folders.isEmpty())
    }

    @Test
    fun booksPointingToMissingFoldersFallBackToRoot() {
        val folders = listOf("folder_1")
        val books = listOf(
            book("A", "folder_1"),
            book("B", "folder_deleted"),
            book("C", ""),
        )
        val normalized = BackupManager.normalizeFolderIds(books, folders.toSet())
        assertEquals("folder_1", normalized[0].folderId)
        assertEquals("", normalized[1].folderId)
        assertEquals("", normalized[2].folderId)
    }
}
