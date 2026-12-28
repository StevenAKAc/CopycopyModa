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

/**
 * v3：新增 reading_sessions（阅读时长的唯一事实来源）。
 * 只加表，不动既有表，老数据完整保留；时间指标从这一刻开始累计。
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `reading_sessions` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `sourceId` TEXT NOT NULL,
                `contentType` TEXT NOT NULL,
                `pathWord` TEXT NOT NULL,
                `title` TEXT NOT NULL,
                `cover` TEXT NOT NULL,
                `startedAt` INTEGER NOT NULL,
                `endedAt` INTEGER NOT NULL,
                `durationMillis` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_sessions_startedAt` ON `reading_sessions` (`startedAt`)")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_reading_sessions_contentType_pathWord` " +
                "ON `reading_sessions` (`contentType`, `pathWord`)"
        )
    }
}

/**
 * v4：给书架 / 文件夹 / 历史加墓碑字段 `deletedAt`。
 * 只加列、不动数据；老版本的行默认 0（未删除），跨设备合并靠它判断「这条是被删掉的」。
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE bookshelf_items ADD COLUMN deletedAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE bookshelf_folders ADD COLUMN deletedAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE reading_history ADD COLUMN deletedAt INTEGER NOT NULL DEFAULT 0")
    }
}

/**
 * v5：文件夹支持跨设备改名同步与手动排序。
 * - uid：稳定身份（旧数据用 id 回填），改名后仍能认出同一文件夹并合并其书籍；
 * - updatedAt：名称/排序/删除的最近变更时间（旧数据用 createdAt 回填）。
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE bookshelf_folders ADD COLUMN uid TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE bookshelf_folders ADD COLUMN uidAliases TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE bookshelf_folders ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE bookshelf_folders SET uid = id WHERE uid = ''")
        db.execSQL("UPDATE bookshelf_folders SET updatedAt = createdAt WHERE updatedAt = 0")
    }
}

/**
 * v6：下载任务增加运行令牌 `runToken`。
 * 防止网络恢复后 WorkManager 自动恢复旧任务（已失败/已被调度器替换）导致实际并发数超过上限。
 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE download_tasks ADD COLUMN runToken TEXT NOT NULL DEFAULT ''")
    }
}
