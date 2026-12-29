package com.mandrecode.tempo.core.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import com.mandrecode.tempo.core.data.entity.PendingChangeEntity
import kotlinx.coroutines.flow.Flow

/** Read and acknowledge pending changes (#546). Triggers write them; nothing in the app inserts one. */
@Dao
interface PendingChangeDao {
    /** Pending changes in the order the records last changed. */
    @Query("SELECT * FROM pending_changes ORDER BY seq ASC")
    suspend fun getAll(): List<PendingChangeEntity>

    @Query("SELECT * FROM pending_changes WHERE uid = :uid AND entityType = :entityType")
    suspend fun get(
        uid: String,
        entityType: String,
    ): PendingChangeEntity?

    @Query("SELECT COUNT(*) FROM pending_changes")
    fun observeCount(): Flow<Int>

    /**
     * Marks a change as delivered. Removes it only if the record has not changed again since it was
     * read — a newer change has a new seq, and a seq is never reused — so an edit made during an
     * upload stays pending.
     * Returns whether it was removed.
     */
    @Query("DELETE FROM pending_changes WHERE uid = :uid AND entityType = :entityType AND seq = :seq")
    suspend fun acknowledge(
        uid: String,
        entityType: String,
        seq: Long,
    ): Int

    @Query("DELETE FROM pending_changes WHERE entityType = :entityType AND uid IN (:uids)")
    suspend fun deleteByKeys(
        entityType: String,
        uids: List<String>,
    )
}
