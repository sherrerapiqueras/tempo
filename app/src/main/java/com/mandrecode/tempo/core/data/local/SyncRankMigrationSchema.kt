package com.mandrecode.tempo.core.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import com.mandrecode.tempo.core.domain.util.FractionalRank

/**
 * Room v18 -> v19 migration (`#659`):
 * - Replaces `sortOrder: Int` with base-62 fractional `rank: String` on `categories`,
 *   `task_sections`, and `tasks` (via SQLite 3.32-safe table rebuild, since API 31 predates
 *   `ALTER TABLE ... DROP COLUMN`).
 * - Adds `spawnEpoch: Int NOT NULL DEFAULT 0` to `tasks`.
 * - Replaces `tasks` sort indexes to sort by `(..., rank, uid)`.
 * - Adds nullable `syncedAt` to `tombstones`.
 * - Creates `synced_records` provenance table.
 */
internal object SyncRankMigrationSchema {
    fun migrate18To19(db: SupportSQLiteDatabase) {
        migrateCategories(db)
        migrateTaskSections(db)
        migrateTasks(db)
        db.execSQL("ALTER TABLE `tombstones` ADD COLUMN `syncedAt` INTEGER DEFAULT NULL")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `synced_records` (" +
                "`uid` TEXT NOT NULL, `entityType` TEXT NOT NULL, " +
                "`serverVersion` INTEGER NOT NULL, `lastSyncedSnapshotJson` TEXT NOT NULL, " +
                "`syncedAt` INTEGER NOT NULL, PRIMARY KEY(`uid`, `entityType`))",
        )
    }

    private fun migrateCategories(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS `categories_new`")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `categories_new` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                "`color` TEXT, `icon` TEXT, `isDefault` INTEGER NOT NULL, " +
                "`rank` TEXT NOT NULL DEFAULT 'a0', `sectionsEnabled` INTEGER NOT NULL DEFAULT 0, " +
                "`uid` TEXT NOT NULL DEFAULT '', `createdAt` INTEGER NOT NULL DEFAULT 0, " +
                "`updatedAt` INTEGER NOT NULL DEFAULT 0)",
        )
        db.execSQL(
            """
            INSERT INTO `categories_new` (
                id, name, color, icon, isDefault, rank, sectionsEnabled, uid, createdAt, updatedAt
            )
            SELECT id, name, color, icon, isDefault, '${FractionalRank.FIRST_KEY}',
                sectionsEnabled, uid, createdAt, updatedAt
            FROM `categories`
            """.trimIndent(),
        )
        val orderedIds = queryIds(db, "SELECT id FROM categories ORDER BY isDefault DESC, sortOrder ASC, id ASC")
        applyRanks(db, "categories_new", orderedIds)
        db.execSQL("DROP TABLE `categories`")
        db.execSQL("ALTER TABLE `categories_new` RENAME TO `categories`")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_categories_uid` ON `categories` (`uid`)")
    }

    private fun migrateTaskSections(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS `task_sections_new`")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `task_sections_new` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `categoryId` INTEGER NOT NULL, " +
                "`name` TEXT NOT NULL, `rank` TEXT NOT NULL DEFAULT 'a0', " +
                "`uid` TEXT NOT NULL DEFAULT '', `createdAt` INTEGER NOT NULL DEFAULT 0, " +
                "`updatedAt` INTEGER NOT NULL DEFAULT 0)",
        )
        db.execSQL(
            """
            INSERT INTO `task_sections_new` (id, categoryId, name, rank, uid, createdAt, updatedAt)
            SELECT id, categoryId, name, '${FractionalRank.FIRST_KEY}', uid, createdAt, updatedAt
            FROM `task_sections`
            """.trimIndent(),
        )
        val grouped = mutableMapOf<Long, MutableList<Long>>()
        db.query("SELECT id, categoryId FROM task_sections ORDER BY categoryId ASC, sortOrder ASC, id ASC").use { c ->
            while (c.moveToNext()) {
                grouped.getOrPut(c.getLong(1)) { mutableListOf() }.add(c.getLong(0))
            }
        }
        grouped.values.forEach { ids -> applyRanks(db, "task_sections_new", ids) }
        db.execSQL("DROP TABLE `task_sections`")
        db.execSQL("ALTER TABLE `task_sections_new` RENAME TO `task_sections`")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_task_sections_categoryId` ON `task_sections` (`categoryId`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_task_sections_uid` ON `task_sections` (`uid`)")
    }

    private fun migrateTasks(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS `tasks_new`")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `tasks_new` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, " +
                "`description` TEXT NOT NULL, `isCompleted` INTEGER NOT NULL, " +
                "`categoryId` INTEGER NOT NULL, `priority` TEXT, `reminderDate` TEXT, " +
                "`periodicity` TEXT, `periodicityInterval` INTEGER NOT NULL, `repeatDays` TEXT, " +
                "`monthDayOption` TEXT, `periodicityEndDate` TEXT, `parentTaskId` INTEGER, " +
                "`rank` TEXT NOT NULL DEFAULT 'a0', `completedAt` TEXT, `nextInstanceId` INTEGER, " +
                "`spawnEpoch` INTEGER NOT NULL DEFAULT 0, `sectionId` INTEGER, " +
                "`uid` TEXT NOT NULL DEFAULT '', `createdAt` INTEGER NOT NULL DEFAULT 0, " +
                "`updatedAt` INTEGER NOT NULL DEFAULT 0)",
        )
        db.execSQL(
            """
            INSERT INTO `tasks_new` (
                id, title, description, isCompleted, categoryId, priority, reminderDate,
                periodicity, periodicityInterval, repeatDays, monthDayOption, periodicityEndDate,
                parentTaskId, rank, completedAt, nextInstanceId, spawnEpoch, sectionId,
                uid, createdAt, updatedAt
            )
            SELECT
                id, title, description, isCompleted, categoryId, priority, reminderDate,
                periodicity, periodicityInterval, repeatDays, monthDayOption, periodicityEndDate,
                parentTaskId, '${FractionalRank.FIRST_KEY}', completedAt, nextInstanceId, 0, sectionId,
                uid, createdAt, updatedAt
            FROM `tasks`
            """.trimIndent(),
        )
        val grouped = mutableMapOf<Pair<Long, Long?>, MutableList<Long>>()
        db
            .query(
                "SELECT id, categoryId, parentTaskId FROM tasks " +
                    "ORDER BY categoryId ASC, parentTaskId ASC, sortOrder ASC, id ASC",
            ).use { c ->
                while (c.moveToNext()) {
                    val parentId = if (c.isNull(2)) null else c.getLong(2)
                    grouped.getOrPut(c.getLong(1) to parentId) { mutableListOf() }.add(c.getLong(0))
                }
            }
        grouped.values.forEach { ids -> applyRanks(db, "tasks_new", ids) }
        db.execSQL("DROP TABLE `tasks`")
        db.execSQL("ALTER TABLE `tasks_new` RENAME TO `tasks`")
        createTaskIndexes(db)
    }

    private fun createTaskIndexes(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_categoryId` ON `tasks` (`categoryId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_parentTaskId` ON `tasks` (`parentTaskId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_sectionId` ON `tasks` (`sectionId`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_tasks_uid` ON `tasks` (`uid`)")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_tasks_categoryId_parentTaskId_isCompleted_rank_uid` " +
                "ON `tasks` (`categoryId`, `parentTaskId`, `isCompleted`, `rank`, `uid`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_tasks_parentTaskId_rank_uid` " +
                "ON `tasks` (`parentTaskId`, `rank`, `uid`)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_reminderDate` ON `tasks` (`reminderDate`)")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_tasks_isCompleted_parentTaskId_completedAt` " +
                "ON `tasks` (`isCompleted`, `parentTaskId`, `completedAt`)",
        )
    }

    private fun queryIds(
        db: SupportSQLiteDatabase,
        sql: String,
    ): List<Long> =
        buildList {
            db.query(sql).use { cursor ->
                while (cursor.moveToNext()) add(cursor.getLong(0))
            }
        }

    private fun applyRanks(
        db: SupportSQLiteDatabase,
        table: String,
        orderedIds: List<Long>,
    ) {
        if (orderedIds.isEmpty()) return
        val ranks = FractionalRank.generateNKeys(orderedIds.size)
        orderedIds.zip(ranks).forEach { (id, rank) ->
            db.execSQL("UPDATE `$table` SET rank = ? WHERE id = ?", arrayOf<Any>(rank, id))
        }
    }
}
