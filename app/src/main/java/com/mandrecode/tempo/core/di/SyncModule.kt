package com.mandrecode.tempo.core.di

import androidx.room.withTransaction
import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.features.sync.data.engine.SyncEngineImpl
import com.mandrecode.tempo.features.sync.data.engine.SyncSideEffectNotifier
import com.mandrecode.tempo.features.sync.data.engine.SyncTransactionRunner
import com.mandrecode.tempo.features.sync.data.repository.SyncStatusRepositoryImpl
import com.mandrecode.tempo.features.sync.domain.repository.SyncEngine
import com.mandrecode.tempo.features.sync.domain.repository.SyncScheduler
import com.mandrecode.tempo.features.sync.domain.repository.SyncStatusRepository
import com.mandrecode.tempo.infrastructure.sync.AndroidSyncSideEffectNotifier
import com.mandrecode.tempo.infrastructure.sync.WorkManagerSyncScheduler
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Hilt bindings for the milestone 2.0 Android sync engine (#294). */
@Module
@InstallIn(SingletonComponent::class)
abstract class SyncModule {
    @Binds
    @Singleton
    abstract fun bindSyncEngine(impl: SyncEngineImpl): SyncEngine

    @Binds
    @Singleton
    abstract fun bindSyncScheduler(impl: WorkManagerSyncScheduler): SyncScheduler

    @Binds
    @Singleton
    abstract fun bindSyncStatusRepository(impl: SyncStatusRepositoryImpl): SyncStatusRepository

    @Binds
    @Singleton
    abstract fun bindSyncSideEffectNotifier(impl: AndroidSyncSideEffectNotifier): SyncSideEffectNotifier

    companion object {
        @Provides
        @Singleton
        fun provideSyncTransactionRunner(database: TempoDatabase): SyncTransactionRunner =
            object : SyncTransactionRunner {
                override suspend fun <R> runInTransaction(block: suspend () -> R): R {
                    val result = database.withTransaction { block() }
                    return result
                }
            }
    }
}
