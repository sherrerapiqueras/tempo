package com.mandrecode.tempo.core.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.mandrecode.tempo.core.data.entity.SyncedCategoryMembershipEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncedCategoryMembershipDao {
    @Query("SELECT * FROM synced_category_memberships")
    suspend fun getAll(): List<SyncedCategoryMembershipEntity>

    @Query("SELECT * FROM synced_category_memberships")
    fun observeAll(): Flow<List<SyncedCategoryMembershipEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(memberships: List<SyncedCategoryMembershipEntity>)

    @Query("DELETE FROM synced_category_memberships")
    suspend fun deleteAll()

    @Transaction
    suspend fun replaceAll(memberships: List<SyncedCategoryMembershipEntity>) {
        deleteAll()
        if (memberships.isNotEmpty()) {
            upsertAll(memberships)
        }
    }
}
