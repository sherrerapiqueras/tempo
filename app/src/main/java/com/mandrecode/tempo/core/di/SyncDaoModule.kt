package com.mandrecode.tempo.core.di

import com.mandrecode.tempo.core.data.local.TempoDatabase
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
}
