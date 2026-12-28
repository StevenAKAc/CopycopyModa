package com.purecopy.reader.feature.detail

import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.domain.model.ChapterGroupMeta
import com.purecopy.reader.domain.model.ChapterItem
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.WorkDetail

/**
 * 离线详情快照（纯逻辑，便于单测）：
 * 完全离线且详情缓存缺失/被清空时，用已完成下载任务拼出最小可读的详情与章节顺序，
 * 保证已下载内容仍可从书架/历史/详情进入阅读，不依赖任何联网请求。
 */
internal object OfflineDetail {

    data class Snapshot(
        val detail: WorkDetail,
        val chapters: List<ChapterItem>,
    )

    fun build(
        type: ContentType,
        pathWord: String,
        tasks: List<DownloadTaskEntity>,
    ): Snapshot? {
        val completed = tasks
            .filter { it.status == "COMPLETED" && it.pathWord == pathWord }
            .sortedBy { it.createdAt }
        if (completed.isEmpty()) return null
        val chapters = completed.mapIndexed { idx, task ->
            ChapterItem(
                id = task.chapterId,
                name = task.chapterName.ifBlank { task.chapterId },
                index = idx,
                groupPathWord = "default",
            )
        }
        val latest = completed.last()
        val detail = WorkDetail(
            sourceId = latest.sourceId,
            contentType = type,
            pathWord = pathWord,
            title = latest.workTitle.ifBlank { latest.chapterName },
            cover = latest.cover,
            groups = listOf(ChapterGroupMeta("default", "默认")),
            lastChapterId = latest.chapterId,
            lastChapterName = latest.chapterName,
        )
        return Snapshot(detail, chapters)
    }
}
