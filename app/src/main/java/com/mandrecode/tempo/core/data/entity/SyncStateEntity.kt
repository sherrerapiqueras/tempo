package com.mandrecode.tempo.core.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Single-row durable sync state bound to the active cloud account (#294).
 *
 * [completedCursor] is only updated when a pull finishes with `hasMore = false` so it is always
 * safe to pass to `POST /v1/sync/push` (the backend rejects cursors carrying a `ceilingTxid`).
 */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey
    val id: Int = SINGLETON_ID,
    val accountId: String? = null,
    val completedCursor: String? = null,
    val pendingPullCursor: String? = null,
    @ColumnInfo(defaultValue = "0")
    val pendingPullIsFullResync: Boolean = false,
    val lastSuccessfulSyncAt: Long? = null,
    val lastAttemptAt: Long? = null,
    @ColumnInfo(defaultValue = "'IDLE'")
    val status: String = STATUS_IDLE,
    val lastErrorKind: String? = null,
    val lastErrorCode: String? = null,
    @ColumnInfo(defaultValue = "0")
    val consecutiveFailures: Int = 0,
    val nextRetryAfterMillis: Long? = null,
) {
    companion object {
        const val SINGLETON_ID = 1
        const val STATUS_IDLE = "IDLE"
        const val STATUS_SYNCING = "SYNCING"
        const val STATUS_FAILED = "FAILED"
    }
}
