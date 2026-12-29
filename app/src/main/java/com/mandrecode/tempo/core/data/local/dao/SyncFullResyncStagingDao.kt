package com.mandrecode.tempo.core.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mandrecode.tempo.core.data.entity.SyncFullResyncStagingEntity

@Dao
interface SyncFullResyncStagingDao {
    @Query("SELECT * FROM sync_full_resync_staging")
    suspend fun getAll(): List<SyncFullResyncStagingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<SyncFullResyncStagingEntity>)

    @Query("DELETE FROM sync_full_resync_staging")
    suspend fun deleteAll()
}
