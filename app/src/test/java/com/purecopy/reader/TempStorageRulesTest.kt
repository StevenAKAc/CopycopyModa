package com.purecopy.reader

import com.purecopy.reader.core.storage.TempStorageRules
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/** v1.6.4：详情缓存写入 .tmp 与备份导入前快照的规则/修剪。 */
class TempStorageRulesTest {

    private val root = File(
        System.getProperty("java.io.tmpdir"),
        "copycopy_storage_rules_${UUID.randomUUID()}",
    ).apply { mkdirs() }

    @After
    fun tearDown() {
        runCatching { root.deleteRecursively() }
    }

    private fun file(name: String, size: Int = 1): File =
        File(root, name).apply { parentFile?.mkdirs(); writeText("x".repeat(size)) }

    @Test
    fun `tmp 写入文件会被识别为残留且不影响正常文件`() {
        val tmp = file("work.json.tmp")
        val normal = file("work.json")
        assertTrue(TempStorageRules.isTmpFile(tmp.name))
        assertFalse(TempStorageRules.isTmpFile(normal.name))
        val list = TempStorageRules.tmpFiles(root)
        assertEquals(listOf("work.json.tmp"), list.map { it.name })
    }

    @Test
    fun `回滚快照按时间名倒序只保留最近七份`() {
        val names = (1..10).map { "pre-merge-${1700000000000L + it}.json" }
        names.forEach { file(it) }
        file("pre-merge-1700000000011.json.tmp")
        file("unrelated.json")

        val deleted = TempStorageRules.prunePreMergeSnapshots(root)

        assertEquals(3, deleted)
        val remain = TempStorageRules.preMergeSnapshots(root).map { it.name }
        assertEquals(names.takeLast(7).reversed(), remain)
        // 修剪只动快照，不误删 .tmp 与无关文件（.tmp 由启动清扫单独处理）
        assertTrue(File(root, "pre-merge-1700000000011.json.tmp").exists())
        assertTrue(File(root, "unrelated.json").exists())
    }

    @Test
    fun `回滚快照命名只认 pre-merge 前缀与 json 后缀`() {
        assertTrue(TempStorageRules.isPreMergeSnapshotName("pre-merge-1700000000000.json"))
        assertFalse(TempStorageRules.isPreMergeSnapshotName("pre-merge-1700000000000.json.tmp"))
        assertFalse(TempStorageRules.isPreMergeSnapshotName("other-1700000000000.json"))
    }
}
