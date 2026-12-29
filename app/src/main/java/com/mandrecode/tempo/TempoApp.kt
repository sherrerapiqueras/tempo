package com.mandrecode.tempo

import android.app.Application
import androidx.compose.ui.ComposeUiFlags
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.WorkManager
import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.core.data.local.security.DatabaseWarmupSignal
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import com.mandrecode.tempo.features.tasks.domain.usecase.PruneOrphanedTaskAttachmentsUseCase
import com.mandrecode.tempo.features.widget.presentation.TodayWidgetUpdater
import com.mandrecode.tempo.infrastructure.reminders.ReminderRefreshScheduler
import com.mandrecode.tempo.infrastructure.sync.SyncChangeObserver
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
@OptIn(ExperimentalComposeUiApi::class)
class TempoApp :
    Application(),
    Configuration.Provider {
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var tempoDatabaseLazy: Lazy<TempoDatabase>

    @Inject
    lateinit var databaseWarmupSignal: DatabaseWarmupSignal

    @Inject
    lateinit var pruneOrphanedTaskAttachments: Lazy<PruneOrphanedTaskAttachmentsUseCase>

    @Inject
    lateinit var todayWidgetUpdater: Lazy<TodayWidgetUpdater>

    @Inject
    lateinit var featureFlags: Lazy<FeatureFlags>

    @Inject
    lateinit var cloudAccountRepository: Lazy<CloudAccountRepository>

    @Inject
    lateinit var syncChangeObserver: Lazy<SyncChangeObserver>

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        val processStartedAtEpochMillis = System.currentTimeMillis()
        ComposeUiFlags.isMediaQueryIntegrationEnabled = true
        super.onCreate()
        // Warm up the database off the main thread as early as possible.
        // DatabaseModule.provideTempoDatabase() blocks its caller on opening Room and a
        // potential one-time SQLCipher-to-SQLite migration (which loads SQLCipher lazily only
        // for legacy encrypted installs); Hilt's Lazy/Provider memoize on first resolution
        // (DoubleCheck), so triggering that resolution here means the first ViewModel that
        // needs the database moments later — on the main thread — finds it already built (or
        // waits only for whatever's left) instead of paying the full cost itself.
        //
        // A failure here (e.g. UnrecoverableDatabaseKeyException) must not crash the process:
        // an uncaught exception on a coroutine without a CoroutineExceptionHandler propagates
        // to this thread's default handler and takes the app down before any UI can show an
        // error. Swallowing it here is safe — Dagger's DoubleCheck doesn't cache a failed
        // resolution, so the real caller (e.g. the first ViewModel) retries and surfaces the
        // same failure properly through the normal call path. CancellationException must still
        // propagate, though — swallowing it would break structured concurrency (e.g. a
        // cancelled applicationScope wouldn't actually stop this coroutine).
        applicationScope.launch {
            try {
                tempoDatabaseLazy.get()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Intentionally ignored — see comment above.
            } finally {
                // Runs on success, failure, and cancellation alike: MainActivity's splash-screen
                // hold only cares that the warm-up attempt has concluded, not how.
                databaseWarmupSignal.markReady()
            }
            // After the warm-up, so it never competes with the first screen for the database.
            // Same failure contract: nothing here may take the app down.
            try {
                pruneOrphanedTaskAttachments.get()(processStartedAtEpochMillis)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Orphans left now are pruned on the next start.
            }
            // Also after the warm-up: it reads the day from the database the moment it starts.
            todayWidgetUpdater.get().start(applicationScope)
            // Local-only Block Store restore check (#291): gated behind CLOUD_ACCOUNT, zero server requests.
            checkCloudSecretRestoreIfEnabled()
            // Start observing account state & pending_changes for debounced sync (#294).
            startSyncChangeObserverIfEnabled()
            // Cancel orphaned unique jobs left by retired scheduled Drive backup (#637) on older debug builds.
            cancelRetiredDriveBackupWork()
            // Re-arm periodic & immediate reminder refresh once per process off the main thread.
            enqueueReminderRefresh()
        }
    }

    private fun enqueueReminderRefresh() {
        try {
            ReminderRefreshScheduler.enqueuePeriodicRefresh(this)
            ReminderRefreshScheduler.enqueueImmediateRefresh(this)
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") _: Exception,
        ) {
            // Best-effort reminder refresh; never crash app startup.
        }
    }

    private fun cancelRetiredDriveBackupWork() {
        try {
            val workManager = WorkManager.getInstance(this)
            workManager.cancelUniqueWork(RETIRED_DRIVE_PERIODIC_WORK)
            workManager.cancelUniqueWork(RETIRED_DRIVE_ONE_TIME_WORK)
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") _: Exception,
        ) {
            // Best-effort cleanup of retired background work; never crash app startup.
        }
    }

    private suspend fun checkCloudSecretRestoreIfEnabled() {
        if (!featureFlags.get().isEnabled(FeatureFlag.CLOUD_ACCOUNT)) return
        try {
            cloudAccountRepository.get().checkSecretRestore()
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") _: Exception,
        ) {
            // Best-effort local probe; never crash app startup.
        }
    }

    private fun startSyncChangeObserverIfEnabled() {
        if (!featureFlags.get().isEnabled(FeatureFlag.CLOUD_ACCOUNT)) return
        try {
            syncChangeObserver.get().start(applicationScope)
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") _: Exception,
        ) {
            // Best-effort sync observation; never crash app startup.
        }
    }

    override val workManagerConfiguration: Configuration
        get() =
            Configuration
                .Builder()
                .setWorkerFactory(workerFactory)
                .build()

    companion object {
        private const val RETIRED_DRIVE_PERIODIC_WORK = "DriveBackupPeriodicWorker"
        private const val RETIRED_DRIVE_ONE_TIME_WORK = "DriveBackupNowWorker"
    }
}
