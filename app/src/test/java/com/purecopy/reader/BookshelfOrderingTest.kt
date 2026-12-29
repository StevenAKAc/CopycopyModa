package com.purecopy.reader

import com.purecopy.reader.core.database.BookshelfEntity
import com.purecopy.reader.feature.bookshelf.BookshelfOrdering
import com.purecopy.reader.feature.bookshelf.BookshelfSort
import org.junit.Assert.assertEquals
import org.junit.Test

/** 书架排序必须支持正序/逆序切换。 */
class BookshelfOrderingTest {

    private fun book(title: String, lastRead: Long) = BookshelfEntity(
        contentType = "MANGA",
        pathWord = title,
        title = title,
        cover = "",
        authors = "",
        lastReadAt = lastRead,
        addedAt = lastRead,
        updatedAt = lastRead,
    )

    private val books = listOf(
        book("B 作品", 200),
        book("A 作品", 300),
        book("C 作品", 100),
    )

    @Test
    fun timeSortReversesWithDirection() {
        // 逆序 = 最近在前
        assertEquals(
            listOf("A 作品", "B 作品", "C 作品"),
            BookshelfOrdering.sort(books, BookshelfSort.TIME, ascending = false).map { it.title },
        )
        // 正序 = 最早在前
        assertEquals(
            listOf("C 作品", "B 作品", "A 作品"),
            BookshelfOrdering.sort(books, BookshelfSort.TIME, ascending = true).map { it.title },
        )
    }

    @Test
    fun titleSortIsAlphabeticalByDefault() {
        assertEquals(
            listOf("A 作品", "B 作品", "C 作品"),
            BookshelfOrdering.sort(books, BookshelfSort.TITLE, ascending = true).map { it.title },
        )
        assertEquals(
            listOf("C 作品", "B 作品", "A 作品"),
            BookshelfOrdering.sort(books, BookshelfSort.TITLE, ascending = false).map { it.title },
        )
    }

    @Test
    fun titleSortUsesChinesePinyinOrder() {
        val list = listOf(
            book("香蕉", 1),
            book("苹果", 2),
            book("阿狸", 3),
            book("中国", 4),
            book("白色", 5),
            book("测试", 6),
        )
        assertEquals(
            listOf("阿狸", "白色", "测试", "苹果", "香蕉", "中国"),
            BookshelfOrdering.sort(list, BookshelfSort.TITLE, ascending = true).map { it.title },
        )
    }
}
