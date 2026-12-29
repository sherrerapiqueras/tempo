package com.mandrecode.tempo.core.domain.repository

/**
 * Pure-Kotlin lookup for whether a record or deletion tombstone has already been exchanged with
 * the cloud sync server (`docs/design/sync-boundary.md`, `#659`).
 */
interface SyncProvenanceStore {
    suspend fun hasRecordSynced(
        uid: String,
        entityType: String,
    ): Boolean

    suspend fun hasTombstoneSynced(
        uid: String,
        entityType: String,
    ): Boolean
}
