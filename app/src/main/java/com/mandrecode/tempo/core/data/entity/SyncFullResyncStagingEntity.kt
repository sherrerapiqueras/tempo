package com.mandrecode.tempo.core.data.entity

import androidx.room.Entity

/**
 * Stages paged `fullResync=true` envelopes across pages so the snapshot replacement and pruning of
 * absent previously synced rows execute atomically in a single transaction once `hasMore = false`.
 */
@Entity(
    tableName = "sync_full_resync_staging",
    primaryKeys = ["uid", "entityType"],
)
data class SyncFullResyncStagingEntity(
    val uid: String,
    val entityType: String,
    val version: Long,
    val deleted: Boolean,
    val deletedAt: Long? = null,
    val updatedAt: Long,
    val payloadJson: String? = null,
)
