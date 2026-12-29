package com.mandrecode.tempo.core.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Shared category membership roles reported by the server in `SyncPullResponse.memberships` (#294).
 * Powers 2.0 sync-boundary enforcement and membership-loss detection without touching local rows.
 */
@Entity(tableName = "synced_category_memberships")
data class SyncedCategoryMembershipEntity(
    @PrimaryKey
    val categoryUid: String,
    val role: String,
    val joinedAt: String,
)
