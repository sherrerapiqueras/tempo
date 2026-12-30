package com.mandrecode.tempo.core.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mandrecode.tempo.core.data.entity.TombstoneEntity

/** Read and purge access to tombstones. Triggers write them; nothing in the app inserts one (#281). */
@Dao
interface TombstoneDao {
    @Query("SELECT * FROM tombstones ORDER BY deletedAt ASC")
    suspend fun getAll(): List<TombstoneEntity>

    @Query("SELECT * FROM tombstones WHERE uid = :uid AND entityType = :entityType")
    suspend fun get(
        uid: String,
        entityType: String,
    ): TombstoneEntity?

    @Query(
        "SELECT EXISTS(SELECT 1 FROM tombstones " +
            "WHERE uid = :uid AND entityType = :entityType AND syncedAt IS NOT NULL)",
    )
    suspend fun isSynced(
        uid: String,
        entityType: String,
    ): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(tombstone: TombstoneEntity)

    @Query("UPDATE tombstones SET syncedAt = :syncedAt WHERE uid = :uid AND entityType = :entityType")
    suspend fun markSynced(
        uid: String,
        entityType: String,
        syncedAt: Long,
    )

    @Query("UPDATE tombstones SET syncedAt = NULL")
    suspend fun clearAllSyncedAt()

    @Query("DELETE FROM tombstones WHERE deletedAt < :cutoffMillis")
    suspend fun purgeOlderThan(cutoffMillis: Long): Int

    @Query("DELETE FROM tombstones WHERE entityType = :entityType AND uid IN (:uids)")
    suspend fun deleteByKeys(
        entityType: String,
        uids: List<String>,
    )
}
