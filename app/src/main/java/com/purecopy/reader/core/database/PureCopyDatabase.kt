package com.purecopy.reader.core.database

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        BookshelfEntity::class,
        ReadingHistoryEntity::class,
        DownloadTaskEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class PureCopyDatabase : RoomDatabase() {
    abstract fun bookshelfDao(): BookshelfDao
    abstract fun readingHistoryDao(): ReadingHistoryDao
    abstract fun downloadTaskDao(): DownloadTaskDao
}
