package com.mandrecode.tempo.infrastructure.sync

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.mandrecode.tempo.core.di.CloudApiBaseUrl
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import com.mandrecode.tempo.features.sync.domain.model.SyncTrigger
import com.mandrecode.tempo.features.sync.domain.repository.SyncScheduler
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock

/**
 * WorkManager-backed [SyncScheduler] (#294):
 * - Periodic sync every 15 minutes (`KEEP`) with `NetworkType.CONNECTED` and exponential backoff.
 * - Debounced on-demand sync (`5s` initial delay, `KEEP`) coalescing bursts of local edits.
 * - Foreground sync throttled with a `30s` cooldown.
 * - Strictly no-op and cancels pending work when flag is off, base URL is blank, or signed out.
 */
@Singleton
class WorkManagerSyncScheduler
    @Inject
    constructor(
        private val workManager: WorkManager,
        private val featureFlags: FeatureFlags,
        private val cloudAccountRepository: CloudAccountRepository,
        @CloudApiBaseUrl private val baseUrl: String,
        private val clock: Clock,
    ) : SyncScheduler {
        private val lastForegroundSyncMs = AtomicLong(0L)

        override fun schedulePeriodicIfActive() {
            if (!isSyncActive()) {
                cancelAll()
                return
            }
            val request =
                PeriodicWorkRequestBuilder<SyncWorker>(PERIODIC_INTERVAL_MINUTES, TimeUnit.MINUTES)
                    .setConstraints(networkConstraints())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_SECONDS, TimeUnit.SECONDS)
                    .setInputData(workDataOf(SyncWorker.KEY_TRIGGER to SyncTrigger.PERIODIC.name))
                    .build()
            workManager.enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        override fun scheduleDebounced() {
            if (!isSyncActive()) return
            enqueueOneTime(
                trigger = SyncTrigger.LOCAL_CHANGE,
                initialDelaySeconds = LOCAL_CHANGE_DEBOUNCE_SECONDS,
            )
        }

        override fun requestForegroundSync() {
            if (!isSyncActive()) return
            val nowMs = clock.now().toEpochMilliseconds()
            val previous = lastForegroundSyncMs.get()
            val elapsed = previous == 0L || nowMs - previous >= FOREGROUND_COOLDOWN_MS
            if (elapsed && lastForegroundSyncMs.compareAndSet(previous, nowMs)) {
                enqueueOneTime(
                    trigger = SyncTrigger.FOREGROUND,
                    initialDelaySeconds = 0L,
                )
            }
        }

        override fun requestImmediateSync() {
            if (!isSyncActive()) return
            enqueueOneTime(
                trigger = SyncTrigger.MANUAL,
                initialDelaySeconds = 0L,
                policy = ExistingWorkPolicy.APPEND_OR_REPLACE,
            )
        }

        override fun cancelAll() {
            lastForegroundSyncMs.set(0L)
            workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
            workManager.cancelUniqueWork(ON_DEMAND_WORK_NAME)
        }

        private fun enqueueOneTime(
            trigger: SyncTrigger,
            initialDelaySeconds: Long,
            policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP,
        ) {
            val builder =
                OneTimeWorkRequestBuilder<SyncWorker>()
                    .setConstraints(networkConstraints())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_SECONDS, TimeUnit.SECONDS)
                    .setInputData(workDataOf(SyncWorker.KEY_TRIGGER to trigger.name))
            if (initialDelaySeconds > 0L) {
                builder.setInitialDelay(initialDelaySeconds, TimeUnit.SECONDS)
            }
            workManager.enqueueUniqueWork(
                ON_DEMAND_WORK_NAME,
                policy,
                builder.build(),
            )
        }

        private fun isSyncActive(): Boolean =
            featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT) &&
                baseUrl.isNotBlank() &&
                cloudAccountRepository.currentAccount.value != null

        private fun networkConstraints(): Constraints =
            Constraints
                .Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

        companion object {
            const val PERIODIC_WORK_NAME = "tempo_sync_periodic"
            const val ON_DEMAND_WORK_NAME = "tempo_sync_on_demand"
            const val PERIODIC_INTERVAL_MINUTES = 15L
            const val LOCAL_CHANGE_DEBOUNCE_SECONDS = 5L
            const val FOREGROUND_COOLDOWN_MS = 30_000L
            const val BACKOFF_DELAY_SECONDS = 30L
        }
    }
