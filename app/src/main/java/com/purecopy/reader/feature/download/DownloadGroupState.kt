package com.purecopy.reader.feature.download

import com.purecopy.reader.core.database.DownloadTaskEntity

/**
 * 下载管理页分组排序与空间占用刷新的稳定性规则（纯函数，便于单测）。
 *
 * 下载进度落库会不断刷新 task.updatedAt；如果作品排序或空间缓存直接依赖 updatedAt，
 * 同时下载两部作品时，每来一次进度就把刚更新的作品顶到最前，列表和墨水屏分页会反复横跳。
 */
internal object DownloadGroupState {

    /** 作品排序时间戳：只用入队时间（createdAt），不随进度刷新变化。 */
    fun latestAt(tasks: List<DownloadTaskEntity>): Long =
        tasks.maxOfOrNull { it.createdAt } ?: 0L

    /**
     * 空间占用缓存签名：只有任务集合、状态、目录或完成时间变化才重算；
     * 下载中的进度刷新（downloadedCount / updatedAt 变化）不触发磁盘遍历，也不清空已有占用数据。
     */
    fun sizeSignature(tasks: List<DownloadTaskEntity>): String =
        tasks.joinToString("|") { task ->
            val completedStamp =
                if (task.status == DownloadScheduler.STATUS_COMPLETED) task.updatedAt else 0L
            "${task.taskId}:${task.status}:${task.localDir}:$completedStamp"
        }

    /**
     * 单章节目录大小缓存戳：直接用 updatedAt。
     *
     * 重算只在 [sizeSignature] 变化（完成/暂停/失败/任务增删）时触发，不会跟着每次进度刷新走；
     * 重算时活跃章节的 updatedAt 已变，会重新扫一次半成品目录拿到最新占用，同时避免取消重试后
     * 命中旧目录的过期缓存。
     */
    fun dirSizeStamp(task: DownloadTaskEntity): Long = task.updatedAt
}
