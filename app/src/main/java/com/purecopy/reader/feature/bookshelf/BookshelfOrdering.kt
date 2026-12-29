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
        val comparator: Comparator<BookshelfEntity> = when (sort) {
            BookshelfSort.TIME -> compareBy<BookshelfEntity> { it.lastReadAt }.thenBy { it.addedAt }
            BookshelfSort.ADDED -> compareBy { it.addedAt }
            BookshelfSort.UPDATED -> compareBy { it.updatedAt }
            // 名称按普通话拼音排序（不是 Unicode 码点）；同音/同名再按路径稳定兜底
            BookshelfSort.TITLE -> {
                val name = NameOrdering.comparator()
                Comparator { a, b ->
                    val c = name.compare(a.title, b.title)
                    if (c != 0) c else a.pathWord.compareTo(b.pathWord)
                }
            }
        }
        return items.sortedWith(if (ascending) comparator else comparator.reversed())
    }
}
