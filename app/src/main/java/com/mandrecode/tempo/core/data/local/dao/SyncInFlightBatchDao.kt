package com.mandrecode.tempo.core.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mandrecode.tempo.core.data.entity.SyncInFlightBatchEntity

@Dao
interface SyncInFlightBatchDao {
    @Query("SELECT * FROM sync_in_flight_batch WHERE id = 1")
    suspend fun get(): SyncInFlightBatchEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(batch: SyncInFlightBatchEntity)

    @Query("DELETE FROM sync_in_flight_batch")
    suspend fun deleteAll()
}
