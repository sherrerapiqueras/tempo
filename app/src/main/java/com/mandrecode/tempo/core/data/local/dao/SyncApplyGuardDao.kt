package com.mandrecode.tempo.core.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mandrecode.tempo.core.data.entity.SyncApplyGuardEntity

@Dao
interface SyncApplyGuardDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enable(guard: SyncApplyGuardEntity = SyncApplyGuardEntity(SyncApplyGuardEntity.SINGLETON_ID))

    @Query("DELETE FROM sync_apply_guard")
    suspend fun disable()
}
