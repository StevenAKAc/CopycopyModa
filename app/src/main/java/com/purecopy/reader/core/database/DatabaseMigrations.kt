package com.purecopy.reader.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v1 -> v2: bookshelf folders + reading-history ordering support.
 *
 * Written as a real migration (instead of relying on the destructive fallback) so
 * existing users keep their bookshelf, history and download records after upgrading.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE bookshelf_items ADD COLUMN folderId TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE bookshelf_items ADD COLUMN lastReadAt INTEGER NOT NULL DEFAULT 0")
        // Seed the new ordering column from the legacy updatedAt value, which was the
        // closest thing to "last interaction" available in v1.
        db.execSQL("UPDATE bookshelf_items SET lastReadAt = updatedAt WHERE lastReadAt = 0")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `bookshelf_folders` (
                `id` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `contentType` TEXT NOT NULL,
                `sortOrder` INTEGER NOT NULL DEFAULT 0,
                `createdAt` INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
    }
}
