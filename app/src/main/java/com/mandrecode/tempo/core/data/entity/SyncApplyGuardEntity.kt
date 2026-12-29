package com.mandrecode.tempo.core.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Transactional marker row read by `JournalSchema` and `EntityIdentitySchema.identity_update_*`
 * triggers (#294). Always empty outside an active sync-apply write transaction; SQLite rolls it
 * back automatically if the process dies mid-apply.
 */
@Entity(tableName = "sync_apply_guard")
data class SyncApplyGuardEntity(
    @PrimaryKey
    val id: Int = SINGLETON_ID,
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}
