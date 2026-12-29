package com.mandrecode.tempo.core.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Persisted in-flight `POST /v1/sync/push` request (#294).
 *
 * Storing the exact serialized JSON body alongside its [idempotencyKey] ensures retries across
 * network drops or process death send byte-identical payloads, avoiding `409 CONFLICT` on replay.
 */
@Entity(tableName = "sync_in_flight_batch")
data class SyncInFlightBatchEntity(
    @PrimaryKey
    val id: Int = SINGLETON_ID,
    val idempotencyKey: String,
    val requestBodyJson: String,
    val cursorUsed: String? = null,
    val entriesJson: String,
    val createdAt: Long,
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}
