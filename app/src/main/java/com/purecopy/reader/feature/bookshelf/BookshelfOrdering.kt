package com.purecopy.reader.feature.bookshelf

import com.purecopy.reader.core.database.BookshelfEntity
import com.purecopy.reader.core.text.NameOrdering

/**
 * 书架排序（纯函数，便于单元测试）。
 *
 * 每种规则先按「自然顺序」升序排，再依据 [ascending] 决定是否反转：
 * 时间类逆序是"最近在前"，书名正序是 A→Z。
 */
internal object BookshelfOrdering {

    fun sort(items: List<BookshelfEntity>, sort: BookshelfSort, ascending: Boolean): List<BookshelfEntity> {
        if (sort == BookshelfSort.TITLE) {
            // 书名按普通话拼音严格排序（内置拼音表+词组读音）；同音/同名再按路径稳定兜底
            return NameOrdering.sortBy(
                items = items,
                selector = { it.title },
                ascending = ascending,
                tieBreaker = { a, b -> a.pathWord.compareTo(b.pathWord) },
            )
        }
        val comparator: Comparator<BookshelfEntity> = when (sort) {
            BookshelfSort.TIME -> compareBy<BookshelfEntity> { it.lastReadAt }.thenBy { it.addedAt }
            BookshelfSort.ADDED -> compareBy { it.addedAt }
            BookshelfSort.UPDATED -> compareBy { it.updatedAt }
            BookshelfSort.TITLE -> error("TITLE handled above")
        }
        return items.sortedWith(if (ascending) comparator else comparator.reversed())
    }
}
