package com.mandrecode.tempo.core.di

import android.content.Context
import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.core.data.local.dao.CategoryDao
import com.mandrecode.tempo.core.data.local.dao.DailyFocusActivityDao
import com.mandrecode.tempo.core.data.local.dao.HabitChainDao
import com.mandrecode.tempo.core.data.local.dao.HabitChainMemberDao
import com.mandrecode.tempo.core.data.local.dao.HabitDao
import com.mandrecode.tempo.core.data.local.dao.TaskAttachmentDao
import com.mandrecode.tempo.core.data.local.dao.TaskDao
import com.mandrecode.tempo.core.data.local.dao.TaskSectionDao
import com.mandrecode.tempo.core.data.local.security.DatabaseDecryptionMigrator
import com.mandrecode.tempo.core.data.local.security.DbPassphraseProvider
import com.mandrecode.tempo.core.data.local.security.KeystoreDbPassphraseProvider
import com.mandrecode.tempo.util.DataMode
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDataMode(): DataMode = DataMode.REAL

    @Provides
    @Singleton
    fun provideDbPassphraseProvider(impl: KeystoreDbPassphraseProvider): DbPassphraseProvider = impl

    /**
     * Hilt's `@Provides` can't be `suspend`, so resolving this singleton blocks its calling
     * thread on a potential one-time SQLCipher-to-SQLite migration and database open.
     * [com.mandrecode.tempo.TempoApp] mitigates this by resolving the same Hilt-memoized
     * singleton on a background coroutine as early as app startup, so this provider is very
     * likely already resolved (or close to it) by the time anything on the main thread — e.g.
     * the first ViewModel — needs it.
     */
    @Provides
    @Singleton
    fun provideTempoDatabase(
        @ApplicationContext context: Context,
        decryptionMigrator: DatabaseDecryptionMigrator,
    ): TempoDatabase =
        runBlocking(Dispatchers.IO) {
            TempoDatabase.getDatabase(context, decryptionMigrator)
        }

    @Provides
    @Singleton
    fun provideTaskDao(database: TempoDatabase): TaskDao = database.taskDao()

    @Provides
    @Singleton
    fun provideCategoryDao(database: TempoDatabase): CategoryDao = database.categoryDao()

    @Provides
    @Singleton
    fun provideHabitDao(database: TempoDatabase): HabitDao = database.habitDao()

    @Provides
    @Singleton
    fun provideHabitChainDao(database: TempoDatabase): HabitChainDao = database.habitChainDao()

    @Provides
    @Singleton
    fun provideHabitChainMemberDao(database: TempoDatabase): HabitChainMemberDao = database.habitChainMemberDao()

    @Provides
    fun provideDailyFocusActivityDao(database: TempoDatabase): DailyFocusActivityDao = database.dailyFocusActivityDao()

    @Provides
    fun provideTaskAttachmentDao(database: TempoDatabase): TaskAttachmentDao = database.taskAttachmentDao()

    @Provides
    fun provideTaskSectionDao(database: TempoDatabase): TaskSectionDao = database.taskSectionDao()
}
