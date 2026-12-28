package com.purecopy.reader.core.di

import android.content.Context
import androidx.room.Room
import com.purecopy.reader.core.database.BookshelfDao
import com.purecopy.reader.core.database.BookshelfFolderDao
import com.purecopy.reader.core.database.DownloadTaskDao
import com.purecopy.reader.core.database.MIGRATION_1_2
import com.purecopy.reader.core.database.MIGRATION_2_3
import com.purecopy.reader.core.database.MIGRATION_3_4
import com.purecopy.reader.core.database.MIGRATION_4_5
import com.purecopy.reader.core.database.MIGRATION_5_6
import com.purecopy.reader.core.database.PureCopyDatabase
import com.purecopy.reader.core.database.ReadingHistoryDao
import com.purecopy.reader.core.database.ReadingSessionDao
import com.purecopy.reader.domain.source.ContentSource
import com.purecopy.reader.source.copymanga.CopyMangaSource
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): PureCopyDatabase {
        return Room.databaseBuilder(
            context,
            PureCopyDatabase::class.java,
            "purecopy.db",
        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).fallbackToDestructiveMigration().build()
    }

    @Provides
    fun provideReadingSessionDao(db: PureCopyDatabase): ReadingSessionDao = db.readingSessionDao()

    @Provides
    fun provideBookshelfDao(db: PureCopyDatabase): BookshelfDao = db.bookshelfDao()

    @Provides
    fun provideBookshelfFolderDao(db: PureCopyDatabase): BookshelfFolderDao = db.bookshelfFolderDao()

    @Provides
    fun provideReadingHistoryDao(db: PureCopyDatabase): ReadingHistoryDao = db.readingHistoryDao()

    @Provides
    fun provideDownloadTaskDao(db: PureCopyDatabase): DownloadTaskDao = db.downloadTaskDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SourceModule {

    @Binds
    @Singleton
    abstract fun bindDefaultContentSource(impl: CopyMangaSource): ContentSource
}
