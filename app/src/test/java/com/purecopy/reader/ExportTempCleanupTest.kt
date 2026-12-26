package com.purecopy.reader

import com.purecopy.reader.feature.download.ExportTempCleanup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/** v1.6.4：导出临时目录清理（含旧版本残留与活跃目录保护）。 */
class ExportTempCleanupTest {

    private val root = File(
        System.getProperty("java.io.tmpdir"),
        "copycopy_export_cleanup_${UUID.randomUUID()}",
    ).apply { mkdirs() }

    @After
    fun tearDown() {
        runCatching { root.deleteRecursively() }
    }

    private fun dir(name: String, vararg files: String): File {
        val d = File(root, name).apply { mkdirs() }
        files.forEach { rel ->
            val f = File(d, rel)
            f.parentFile?.mkdirs()
            f.writeText("x")
        }
        return d
    }

    @Test
    fun `临时目录命名规则覆盖导出与EPUB暂存且不误伤其它缓存`() {
        assertTrue(ExportTempCleanup.isTempName("exports_1700000000000"))
        assertTrue(ExportTempCleanup.isTempName("epub_stage_1700000000000"))
        assertTrue(ExportTempCleanup.isTempName("exports"))
        assertFalse(ExportTempCleanup.isTempName("image_cache"))
        assertFalse(ExportTempCleanup.isTempName("okhttp_cache"))
    }

    @Test
    fun `残留的旧版本导出目录与EPUB暂存会被清理`() {
        val exp = dir("exports_1700000000000", "作品.epub", "作品 第001话-第006话.zip")
        val stage = dir("epub_stage_1700000000001", "OEBPS/content.opf")
        val other = dir("image_cache", "keep.jpg")

        val removed = ExportTempCleanup.cleanup(root, emptySet())

        assertEquals(2, removed.entries)
        assertEquals(3, removed.files)
        assertEquals(3L, removed.bytes)
        assertFalse(exp.exists())
        assertFalse(stage.exists())
        assertTrue(other.exists())
        assertEquals(0, ExportTempCleanup.countRemaining(root, emptySet()))
    }

    @Test
    fun `活跃目录受保护不会被清扫误删`() {
        val active = dir("exports_1700000000002", "作品.epub")
        val stale = dir("exports_1700000000003", "旧.epub")
        val stage = dir("epub_stage_1700000000004", "OEBPS/a")

        val removed = ExportTempCleanup.cleanup(root, setOf(active.name))

        assertEquals(2, removed.entries)
        assertTrue(active.exists())
        assertTrue(File(active, "作品.epub").exists())
        assertFalse(stale.exists())
        assertFalse(stage.exists())
    }

    @Test
    fun `只剩活跃目录时不再有可清扫残留`() {
        val active = dir("exports_1700000000005", "作品.epub")
        ExportTempCleanup.cleanup(root, setOf(active.name))
        assertEquals(0, ExportTempCleanup.countRemaining(root, setOf(active.name)))
        assertTrue(active.exists())
    }

    @Test
    fun `清理前可统计待清理大小且不含活跃目录`() {
        dir("exports_1700000000006", "a.epub")
        dir("epub_stage_1700000000007", "OEBPS/opf")
        dir("exports_active", "keep.epub")
        dir("image_cache", "keep.jpg")

        val usage = ExportTempCleanup.usage(root, setOf("exports_active"))

        assertEquals(2, usage.entries)
        assertEquals(2, usage.files)
        assertEquals(2L, usage.bytes)
        assertEquals(2, ExportTempCleanup.countRemaining(root, setOf("exports_active")))
    }
}
