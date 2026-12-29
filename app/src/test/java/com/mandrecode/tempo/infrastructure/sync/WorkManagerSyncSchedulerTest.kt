package com.mandrecode.tempo.infrastructure.sync

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant

class WorkManagerSyncSchedulerTest {
    private val workManager = mockk<WorkManager>(relaxed = true)
    private val accountFlow = MutableStateFlow<CloudAccount?>(null)
    private val accountRepo = mockk<CloudAccountRepository> { every { currentAccount } returns accountFlow }
    private var nowMs = 100_000L
    private val clock =
        object : Clock {
            override fun now(): Instant = Instant.fromEpochMilliseconds(nowMs)
        }
    private val activeAccount =
        CloudAccount(
            accountId = "acc-1",
            deviceId = "dev-1",
        )

    private fun scheduler(
        flagEnabled: Boolean = true,
        baseUrl: String = "https://api.example.com",
    ) = WorkManagerSyncScheduler(
        workManager = workManager,
        featureFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to flagEnabled),
        cloudAccountRepository = accountRepo,
        baseUrl = baseUrl,
        clock = clock,
    )

    @Test
    fun givenNoAccountOrFlagOffOrBlankUrl_whenScheduled_thenEnqueuesNothing() {
        accountFlow.value = null
        scheduler().schedulePeriodicIfActive()
        scheduler().scheduleDebounced()
        scheduler().requestForegroundSync()
        scheduler().requestImmediateSync()

        accountFlow.value = activeAccount
        scheduler(flagEnabled = false).scheduleDebounced()
        scheduler(baseUrl = " ").scheduleDebounced()

        verify(exactly = 0) { workManager.enqueueUniquePeriodicWork(any(), any(), any<PeriodicWorkRequest>()) }
        verify(exactly = 0) { workManager.enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>()) }
        verify(exactly = 1) { workManager.cancelUniqueWork(WorkManagerSyncScheduler.PERIODIC_WORK_NAME) }
        verify(exactly = 1) { workManager.cancelUniqueWork(WorkManagerSyncScheduler.ON_DEMAND_WORK_NAME) }
    }

    @Test
    fun givenActiveAccount_whenSchedulingPeriodicAndDebounced_thenUsesKeepAndExpectedNames() {
        accountFlow.value = activeAccount
        val sched = scheduler()

        sched.schedulePeriodicIfActive()
        sched.scheduleDebounced()

        verify(exactly = 1) {
            workManager.enqueueUniquePeriodicWork(
                WorkManagerSyncScheduler.PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                any<PeriodicWorkRequest>(),
            )
        }
        verify(exactly = 1) {
            workManager.enqueueUniqueWork(
                WorkManagerSyncScheduler.ON_DEMAND_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                any<OneTimeWorkRequest>(),
            )
        }
    }

    @Test
    fun givenForegroundSync_whenCalledWithinCooldown_thenThrottlesUntilElapsed() {
        accountFlow.value = activeAccount
        val sched = scheduler()

        sched.requestForegroundSync()
        nowMs += 10_000L
        sched.requestForegroundSync()
        nowMs += 25_000L
        sched.requestForegroundSync()

        verify(exactly = 2) {
            workManager.enqueueUniqueWork(
                WorkManagerSyncScheduler.ON_DEMAND_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                any<OneTimeWorkRequest>(),
            )
        }
        assertThat(nowMs).isEqualTo(135_000L)
    }

    @Test
    fun givenImmediateSync_whenRequested_thenUsesAppendOrReplacePolicy() {
        accountFlow.value = activeAccount

        scheduler().requestImmediateSync()

        verify(exactly = 1) {
            workManager.enqueueUniqueWork(
                WorkManagerSyncScheduler.ON_DEMAND_WORK_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                any<OneTimeWorkRequest>(),
            )
        }
    }
}
