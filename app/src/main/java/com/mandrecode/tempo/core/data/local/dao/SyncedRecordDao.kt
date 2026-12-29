package com.mandrecode.tempo.core.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mandrecode.tempo.core.data.entity.SyncedRecordEntity

@Dao
interface SyncedRecordDao {
    @Query("SELECT EXISTS(SELECT 1 FROM synced_records WHERE uid = :uid AND entityType = :entityType)")
    suspend fun exists(
        uid: String,
        entityType: String,
    ): Boolean

    @Query("SELECT * FROM synced_records WHERE uid = :uid AND entityType = :entityType")
    suspend fun get(
        uid: String,
        entityType: String,
    ): SyncedRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: SyncedRecordEntity)

    @Query("DELETE FROM synced_records WHERE uid = :uid AND entityType = :entityType")
    suspend fun delete(
        uid: String,
        entityType: String,
    )
}
