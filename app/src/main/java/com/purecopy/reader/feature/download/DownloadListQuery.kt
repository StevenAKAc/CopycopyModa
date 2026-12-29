package com.purecopy.reader.feature.download

import com.purecopy.reader.core.text.NameOrdering
import com.purecopy.reader.domain.model.ContentType

/**
 * 离线下载列表的本地检索（纯函数，便于单元测试）。
 *
 * 与网络搜索完全独立：这里只在本机已下载的作品/章节里筛选。
 */
internal object DownloadListQuery {

    fun filterAndSort(
        groups: List<DownloadWorkGroup>,
        query: String,
        type: ContentType?,
        sort: DownloadSort,
        ascending: Boolean = sort.naturalAscending,
    ): List<DownloadWorkGroup> {
        val keyword = query.trim()
        val filtered = groups.filter { group ->
            val typeOk = type == null || group.contentType == type
            val keywordOk = keyword.isEmpty() ||
                group.title.contains(keyword, ignoreCase = true) ||
                group.tasks.any { it.chapterName.contains(keyword, ignoreCase = true) }
            typeOk && keywordOk
        }
        if (sort == DownloadSort.NAME) {
            // 名称按普通话拼音严格排序（内置拼音表+词组读音）；同音/同名再按 key 稳定兜底
            return NameOrdering.sortBy(
                items = filtered,
                selector = { it.title },
                ascending = ascending,
                tieBreaker = { a, b -> a.key.compareTo(b.key) },
            )
        }
        val cmp: Comparator<DownloadWorkGroup> = when (sort) {
            DownloadSort.RECENT -> compareBy { it.latestAt }
            DownloadSort.NAME -> error("NAME handled above")
            DownloadSort.SIZE -> compareBy { it.sizeBytes }
            DownloadSort.CHAPTERS -> compareBy { it.tasks.size }
        }
        // 用比较器反转而不是反转结果列表，并列项才能保持原顺序
        return filtered.sortedWith(if (ascending) cmp else cmp.reversed())
    }
}
