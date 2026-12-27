package com.purecopy.reader.core.database

/**
 * 书架文件夹的纯逻辑工具（便于单测）：
 * - 手动排序：把目标文件夹与相邻项交换后归一化为 0..n-1 的 sortOrder；
 * - 孤儿归属：书指向的文件夹不存在（已被删除/旧版本残留）时识别出来，供自愈清回根目录。
 */
internal object FolderMaintenance {

    fun ordered(folders: List<BookshelfFolderEntity>): List<BookshelfFolderEntity> =
        folders.sortedWith(compareBy<BookshelfFolderEntity>({ it.sortOrder }, { it.createdAt }, { it.id }))

    /** 把 [folderId] 向左/右移动 [delta] 位；返回按新顺序排列、sortOrder 归一化的完整列表。 */
    fun move(
        folders: List<BookshelfFolderEntity>,
        folderId: String,
        delta: Int,
    ): List<BookshelfFolderEntity> {
        val current = ordered(folders)
        val index = current.indexOfFirst { it.id == folderId }
        val reordered = current.toMutableList()
        if (index >= 0 && delta != 0) {
            val target = (index + delta).coerceIn(0, current.lastIndex)
            if (target != index) {
                val moving = reordered.removeAt(index)
                reordered.add(target, moving)
            }
        }
        return reordered.mapIndexed { i, folder ->
            if (folder.sortOrder == i) folder else folder.copy(sortOrder = i)
        }
    }

    /** 找出 folderId 指向已不存在/已删除文件夹的书。 */
    fun orphans(
        books: List<BookshelfEntity>,
        activeFolderIds: Set<String>,
    ): List<BookshelfEntity> = books.filter { book ->
        book.folderId.isNotBlank() && book.folderId !in activeFolderIds
    }
}
