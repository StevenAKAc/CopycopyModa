package com.purecopy.reader.feature.detail

import com.purecopy.reader.core.time.FriendlyTime
import com.purecopy.reader.domain.model.ChapterItem

/**
 * 「续读 / 开始阅读」应该落到哪一话。
 *
 * 阅读历史与书架是本地库里的数据，读一次只要几毫秒；但只要还没读回来（[ready] 为 false），
 * 就**不能**退回第一话。否则用户在进度就绪前的那一下点击，会从第一话重新开始，
 * 阅读器还会立刻把「第一话 · 第 0 页」写回历史，把真实进度覆盖掉。
 */
internal object ResumeTarget {

    fun resolve(
        ready: Boolean,
        resumeChapterId: String?,
        chapters: List<ChapterItem>,
    ): String? {
        if (!ready) return null
        val recorded = resumeChapterId?.takeIf { it.isNotBlank() }
        return recorded ?: chapters.firstOrNull()?.id
    }
}

/**
 * 「最近更新」的取值：作品级 [detailUpdatedAt] 与目录里各话的时间取最新的一条。
 *
 * 接口偶发不给作品级时间（镜像精简响应、网页兜底解析），单看一个字段这一行就会整行消失；
 * 目录里每一话的 `datetime_created` 正好能补上，取最大值即最近一次更新。
 * 统一先归一化成 `yyyy-MM-dd` 再比大小，避免 `2026/12/04` 与 `2026-12-04` 混排比错。
 */
internal object LatestUpdate {

    fun pick(detailUpdatedAt: String, chapterDates: List<String>): String {
        val candidates = (listOf(detailUpdatedAt) + chapterDates)
            .map { FriendlyTime.normalize(it) }
            .filter { it.isNotEmpty() }
        return candidates.maxOrNull().orEmpty()
    }

    fun label(detailUpdatedAt: String, chapters: List<ChapterItem>): String =
        FriendlyTime.updatedLabel(pick(detailUpdatedAt, chapters.map { it.updatedAt }))

    /** 这个时间字段是不是能用（含各种格式变体）。 */
    fun isUsable(raw: String): Boolean = FriendlyTime.isUsableDate(raw)
}
