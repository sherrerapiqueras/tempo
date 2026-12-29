package com.mandrecode.tempo.core.data.local

import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Room v19 -> v20 migration adding durable sync metadata tables and the transactional
 * `sync_apply_guard` marker (#294). Column definitions match Room's exported `20.json` schema.
 */
internal object SyncSchemaMigration {
    fun migrate19To20(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `sync_state` (" +
                "`id` INTEGER NOT NULL, " +
                "`accountId` TEXT, " +
                "`completedCursor` TEXT, " +
                "`pendingPullCursor` TEXT, " +
                "`pendingPullIsFullResync` INTEGER NOT NULL DEFAULT 0, " +
                "`lastSuccessfulSyncAt` INTEGER, " +
                "`lastAttemptAt` INTEGER, " +
                "`status` TEXT NOT NULL DEFAULT 'IDLE', " +
                "`lastErrorKind` TEXT, " +
                "`lastErrorCode` TEXT, " +
                "`consecutiveFailures` INTEGER NOT NULL DEFAULT 0, " +
                "`nextRetryAfterMillis` INTEGER, " +
                "PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `synced_category_memberships` (" +
                "`categoryUid` TEXT NOT NULL, " +
                "`role` TEXT NOT NULL, " +
                "`joinedAt` TEXT NOT NULL, " +
                "PRIMARY KEY(`categoryUid`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `sync_in_flight_batch` (" +
                "`id` INTEGER NOT NULL, " +
                "`idempotencyKey` TEXT NOT NULL, " +
                "`requestBodyJson` TEXT NOT NULL, " +
                "`cursorUsed` TEXT, " +
                "`entriesJson` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `sync_full_resync_staging` (" +
                "`uid` TEXT NOT NULL, " +
                "`entityType` TEXT NOT NULL, " +
                "`version` INTEGER NOT NULL, " +
                "`deleted` INTEGER NOT NULL, " +
                "`deletedAt` INTEGER, " +
                "`updatedAt` INTEGER NOT NULL, " +
                "`payloadJson` TEXT, " +
                "PRIMARY KEY(`uid`, `entityType`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `sync_apply_guard` (" +
                "`id` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`))",
        )
    }
}
