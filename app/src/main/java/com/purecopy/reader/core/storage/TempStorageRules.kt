package com.purecopy.reader.core.storage

import java.io.File

/**
 * 其它临时文件（详情缓存写入、备份导入前快照）的命名规则与纯逻辑，便于单元测试。
 */
object TempStorageRules {
    const val PRE_MERGE_KEEP = 7

    fun isTmpFile(name: String): Boolean = name.endsWith(".tmp")

    fun isPreMergeSnapshotName(name: String): Boolean =
        name.startsWith("pre-merge-") && name.endsWith(".json")

    private fun listFiles(dir: File?): List<File> =
        runCatching { dir?.listFiles()?.filter { it.isFile }.orEmpty() }
            .getOrDefault(emptyList())

    /** 指定目录下的 .tmp 写入残留文件（非递归）。 */
    fun tmpFiles(dir: File?): List<File> = listFiles(dir).filter { isTmpFile(it.name) }

    /** 导入前回滚快照，按文件名倒序（最新在前）。 */
    fun preMergeSnapshots(dir: File?): List<File> =
        listFiles(dir).filter { isPreMergeSnapshotName(it.name) }
            .sortedByDescending { it.name }

    /** 修剪超过 [keep] 份的旧回滚快照，返回删除份数。 */
    fun prunePreMergeSnapshots(dir: File?, keep: Int = PRE_MERGE_KEEP): Int {
        var deleted = 0
        preMergeSnapshots(dir).drop(keep.coerceAtLeast(0)).forEach { file ->
            if (runCatching { file.delete() }.getOrDefault(false)) deleted++
        }
        return deleted
    }
}
