package com.purecopy.reader

import com.purecopy.reader.core.backup.BackupCrypto
import com.purecopy.reader.core.backup.BackupSnapshotCodec
import com.purecopy.reader.core.backup.PureCopyBackupPayload
import com.purecopy.reader.core.database.BookshelfEntity
import com.purecopy.reader.core.database.ReadingHistoryEntity
import com.purecopy.reader.core.database.ReadingSessionEntity
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.6.5：备份 v4 按书籍唯一主键聚合、旧版兼容、会话跨设备 ID 归零与 AES 加密。 */
class BackupV4AndCryptoTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun session(path: String, start: Long, dur: Long, id: Long = 0, title: String = "作品") =
        ReadingSessionEntity(
            id = id,
            contentType = "MANGA",
            pathWord = path,
            title = title,
            cover = "cover-$path",
            startedAt = start,
            endedAt = start + dur,
            durationMillis = dur,
        )

    @Test
    fun `v4 以书籍主键聚合书架历史会话且元数据只出现一份`() {
        val shelf = listOf(
            BookshelfEntity(
                contentType = "MANGA",
                pathWord = "work1",
                title = "作品一",
                cover = "cover1",
                authors = "作者A",
                folderId = "folder_1",
                lastReadChapterName = "第3话",
                updatedAt = 1000L,
                lastReadAt = 900L,
            ),
        )
        val history = listOf(
            ReadingHistoryEntity(
                contentType = "MANGA",
                pathWord = "work1",
                title = "作品一",
                cover = "cover1",
                chapterId = "ch3",
                chapterName = "第3话",
                readAt = 900L,
            ),
        )
        val sessions = listOf(
            session("work1", 100L, 20_000),
            session("work1", 50L, 10_000),
            session("work2", 200L, 5_000, title = "作品二"),
        )

        val works = BackupSnapshotCodec.buildWorks(shelf, history, sessions)
        assertEquals(2, works.size)
        assertTrue(works.containsKey("copymanga|MANGA|work1"))
        val w1 = works.getValue("copymanga|MANGA|work1")
        assertEquals("作品一", w1.title)
        assertEquals("cover1", w1.cover)
        assertEquals("作者A", w1.shelf?.authors)
        assertEquals("folder_1", w1.shelf?.folderId)
        assertEquals("第3话", w1.history?.chapterName)
        // 同书多条会话按开始时间排序，且只保存在书籍下面
        assertEquals(listOf(50L, 100L), w1.sessions.map { it.startedAt })
        val works2 = works.getValue("copymanga|MANGA|work2")
        assertEquals("作品二", works2.title)
        assertTrue(works2.shelf == null && works2.history == null)

        // 展开回三张表：书籍标识与元数据从父级恢复，会话 ID 一律归零由目标设备重分配
        val payload = PureCopyBackupPayload(works = works)
        val expanded = BackupSnapshotCodec.expand(payload)
        assertEquals(1, expanded.shelf.size)
        assertEquals("作品一", expanded.shelf.single().title)
        assertEquals("folder_1", expanded.shelf.single().folderId)
        assertEquals(1, expanded.history.size)
        assertEquals("ch3", expanded.history.single().chapterId)
        assertEquals("作品一", expanded.history.single().title)
        assertEquals(3, expanded.sessions.size)
        assertTrue(expanded.sessions.all { it.id == 0L })
        assertEquals("作品二", expanded.sessions.first { it.pathWord == "work2" }.title)
        assertEquals(900L, expanded.history.single().readAt)
        // 聚合后同一本书不再在每条会话里重复存书名/封面
        val encoded = json.encodeToString(PureCopyBackupPayload.serializer(), payload)
        assertTrue(encoded.contains("\"works\""))
        assertTrue(encoded.contains("copymanga|MANGA|work1"))
    }

    @Test
    fun `同一开始时间的重复会话导出时只保留更完整的一条`() {
        val sessions = listOf(
            session("w", 100L, 10_000),
            session("w", 100L, 30_000),
        )
        val work = BackupSnapshotCodec.buildWorks(emptyList(), emptyList(), sessions).getValue("copymanga|MANGA|w")
        assertEquals(1, work.sessions.size)
        assertEquals(30_000L, work.sessions.single().durationMillis)
    }

    @Test
    fun `v3 旧版平铺备份仍可解码并展开`() {
        val legacy = """
            {"schemaVersion":3,"exportedAt":1,"bookshelf":[],"folders":[],
             "history":[{"contentType":"NOVEL","pathWord":"n1","title":"旧书","cover":"","chapterId":"v1","chapterName":"第一卷","readAt":12}],
             "readingSessions":[{"id":88,"contentType":"NOVEL","pathWord":"n1","title":"旧书","cover":"","startedAt":1,"endedAt":2,"durationMillis":1}]}
        """.trimIndent()
        val payload = json.decodeFromString(PureCopyBackupPayload.serializer(), legacy)
        assertEquals(3, payload.schemaVersion)
        val expanded = BackupSnapshotCodec.expand(payload)
        assertEquals(1, expanded.history.size)
        assertEquals("旧书", expanded.history.single().title)
        // 旧文件保留的旧设备 id 会在合并阶段归零（见 SnapshotMergerTest）
        assertEquals(1, expanded.sessions.size)
    }

    @Test
    fun `加密备份可跨设备解密且密文不泄露书目信息`() {
        val plain = """{"works":{"copymanga|MANGA|secret-work":{"title":"秘密作品名","cover":"https://example/cover.jpg"}}}"""
        val encrypted = BackupCrypto.encrypt(plain)
        assertTrue(BackupCrypto.isEncrypted(encrypted))
        assertTrue(encrypted.contains(BackupCrypto.FORMAT))
        assertFalse(encrypted.contains("秘密作品名"))
        assertFalse(encrypted.contains("secret-work"))
        assertEquals(plain, BackupCrypto.decryptIfNeeded(encrypted))

        // 每次随机 IV，同明文密文不同
        val encrypted2 = BackupCrypto.encrypt(plain)
        assertTrue(encrypted2 != encrypted)
        assertEquals(plain, BackupCrypto.decryptIfNeeded(encrypted2))
    }

    @Test
    fun `明文旧备份原样通过且篡改密文解密失败`() {
        val plain = """{"schemaVersion":3,"works":{}}"""
        assertEquals(plain, BackupCrypto.decryptIfNeeded(plain))

        val encrypted = BackupCrypto.encrypt(plain)
        // 改坏密文数据中的字符
        val marker = "\"data\":\""
        val idx = encrypted.indexOf(marker)
        assertTrue(idx >= 0)
        val pos = idx + marker.length + 2
        val ch = encrypted[pos]
        val tampered = encrypted.substring(0, pos) + (if (ch == 'A') 'B' else 'A') + encrypted.substring(pos + 1)
        val failed = runCatching { BackupCrypto.decryptIfNeeded(tampered) }.isFailure
        assertTrue("篡改密文必须解密失败", failed)
    }
}
