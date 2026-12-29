package com.mandrecode.tempo.core.data.entity

import androidx.room.Entity

/**
 * Tracks every record previously exchanged with the cloud backend (`docs/design/sync-boundary.md`,
 * `docs/design/conflict-resolution.md`). Used for tombstone provenance, sparse patch diffing, and
 * deciding whether detaching a periodic spawn must increment `spawnEpoch` (#659).
 */
@Entity(
    tableName = "synced_records",
    primaryKeys = ["uid", "entityType"],
)
data class SyncedRecordEntity(
    val uid: String,
    val entityType: String,
    val serverVersion: Long,
    val lastSyncedSnapshotJson: String,
    val syncedAt: Long,
)
