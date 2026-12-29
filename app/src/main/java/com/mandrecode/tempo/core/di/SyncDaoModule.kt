package com.mandrecode.tempo.core.di

import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.core.data.local.dao.PendingChangeDao
import com.mandrecode.tempo.core.data.local.dao.SyncApplyGuardDao
import com.mandrecode.tempo.core.data.local.dao.SyncFullResyncStagingDao
import com.mandrecode.tempo.core.data.local.dao.SyncInFlightBatchDao
import com.mandrecode.tempo.core.data.local.dao.SyncStateDao
import com.mandrecode.tempo.core.data.local.dao.SyncedCategoryMembershipDao
import com.mandrecode.tempo.core.data.local.dao.SyncedRecordDao
import com.mandrecode.tempo.core.data.local.dao.TombstoneDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
object SyncDaoModule {
    @Provides
    fun provideTombstoneDao(database: TempoDatabase): TombstoneDao = database.tombstoneDao()

    @Provides
    fun provideSyncedRecordDao(database: TempoDatabase): SyncedRecordDao = database.syncedRecordDao()

    @Provides
    fun providePendingChangeDao(database: TempoDatabase): PendingChangeDao = database.pendingChangeDao()

    @Provides
    fun provideSyncStateDao(database: TempoDatabase): SyncStateDao = database.syncStateDao()

    @Provides
    fun provideSyncedCategoryMembershipDao(database: TempoDatabase): SyncedCategoryMembershipDao {
        val dao = database.syncedCategoryMembershipDao()
        return dao
    }

    @Provides
    fun provideSyncInFlightBatchDao(database: TempoDatabase): SyncInFlightBatchDao = database.syncInFlightBatchDao()

    @Provides
    fun provideSyncFullResyncStagingDao(database: TempoDatabase): SyncFullResyncStagingDao {
        val dao = database.syncFullResyncStagingDao()
        return dao
    }

    @Provides
    fun provideSyncApplyGuardDao(database: TempoDatabase): SyncApplyGuardDao = database.syncApplyGuardDao()
}
