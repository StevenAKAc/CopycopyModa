package com.purecopy.reader.core.database

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        BookshelfEntity::class,
        BookshelfFolderEntity::class,
        ReadingHistoryEntity::class,
        DownloadTaskEntity::class,
        ReadingSessionEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class PureCopyDatabase : RoomDatabase() {
    abstract fun bookshelfDao(): BookshelfDao
    abstract fun bookshelfFolderDao(): BookshelfFolderDao
    abstract fun readingHistoryDao(): ReadingHistoryDao
    abstract fun downloadTaskDao(): DownloadTaskDao
    abstract fun readingSessionDao(): ReadingSessionDao
}
