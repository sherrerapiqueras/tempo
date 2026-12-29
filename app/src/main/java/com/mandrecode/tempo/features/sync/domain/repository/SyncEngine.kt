package com.mandrecode.tempo.features.sync.domain.repository

import com.mandrecode.tempo.features.sync.domain.model.SyncRunResult
import com.mandrecode.tempo.features.sync.domain.model.SyncTrigger

/** Orchestrates delta sync cycles against the Tempo backend (#294). */
interface SyncEngine {
    suspend fun syncNow(trigger: SyncTrigger): SyncRunResult

    /**
     * Clears sync metadata, memberships, staging, in-flight push state, `synced_records`, and
     * `tombstones.syncedAt` without deleting any live local user data.
     */
    suspend fun clearSyncState()
}
