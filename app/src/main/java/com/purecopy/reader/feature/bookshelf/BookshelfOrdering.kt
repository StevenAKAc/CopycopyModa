package com.purecopy.reader.feature.bookshelf

import com.purecopy.reader.core.database.BookshelfEntity

/**
 * 书架排序（纯函数，便于单元测试）。
 *
 * 每种规则先按「自然顺序」升序排，再依据 [ascending] 决定是否反转：
 * 时间类逆序是"最近在前"，书名正序是 A→Z。
 */
internal object BookshelfOrdering {

    fun sort(items: List<BookshelfEntity>, sort: BookshelfSort, ascending: Boolean): List<BookshelfEntity> {
        val comparator: Comparator<BookshelfEntity> = when (sort) {
            BookshelfSort.TIME -> compareBy<BookshelfEntity> { it.lastReadAt }.thenBy { it.addedAt }
            BookshelfSort.ADDED -> compareBy { it.addedAt }
            BookshelfSort.UPDATED -> compareBy { it.updatedAt }
            BookshelfSort.TITLE -> compareBy { it.title.lowercase() }
        }
        return items.sortedWith(if (ascending) comparator else comparator.reversed())
    }
}
