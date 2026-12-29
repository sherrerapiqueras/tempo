package com.mandrecode.tempo.infrastructure.sync

import androidx.room.InvalidationTracker
import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import com.mandrecode.tempo.features.sync.domain.repository.SyncEngine
import com.mandrecode.tempo.features.sync.domain.repository.SyncScheduler
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SyncChangeObserverTest {
    private val tracker = mockk<InvalidationTracker>(relaxed = true)
    private val database = mockk<TempoDatabase> { every { invalidationTracker } returns tracker }
    private val accountFlow = MutableStateFlow<CloudAccount?>(null)
    private val accountRepo = mockk<CloudAccountRepository> { every { currentAccount } returns accountFlow }
    private val scheduler = mockk<SyncScheduler>(relaxed = true)
    private val syncEngine = mockk<SyncEngine>(relaxed = true)

    @Test
    fun givenFlagDisabled_whenStarted_thenNeverObservesDatabase() {
        val observer =
            SyncChangeObserver(
                database = database,
                cloudAccountRepository = accountRepo,
                syncScheduler = scheduler,
                syncEngine = syncEngine,
                featureFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to false),
            )

        observer.start(mockk(relaxed = true))

        verify(exactly = 0) { tracker.addObserver(any()) }
    }

    @Test
    fun givenAccountAddedThenCleared_whenHandled_thenAttachesSchedulesAndCleansUpOnDisconnect() =
        runTest {
            val captured = slot<InvalidationTracker.Observer>()
            every { tracker.addObserver(capture(captured)) } returns Unit
            val observer =
                SyncChangeObserver(
                    database = database,
                    cloudAccountRepository = accountRepo,
                    syncScheduler = scheduler,
                    syncEngine = syncEngine,
                    featureFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to true),
                )

            observer.onAccountIdChanged(null)
            verify(exactly = 0) { scheduler.cancelAll() }

            observer.onAccountIdChanged("acc-1")
            captured.captured.onInvalidated(setOf(SyncChangeObserver.PENDING_CHANGES_TABLE))
            observer.onAccountIdChanged(null)

            verify(exactly = 1) { tracker.addObserver(any()) }
            verify(exactly = 1) { scheduler.schedulePeriodicIfActive() }
            verify(exactly = 1) { scheduler.scheduleDebounced() }
            verify(exactly = 1) { tracker.removeObserver(any()) }
            verify(exactly = 1) { scheduler.cancelAll() }
            coVerify(exactly = 1) { syncEngine.clearSyncState() }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun givenStartCalledTwice_whenAccountFlowTransitionsAndClearFails_thenObservesOnceAndIsolatesError() =
        runTest(UnconfinedTestDispatcher()) {
            coEvery { syncEngine.clearSyncState() } throws IllegalStateException("db closed")
            val observer =
                SyncChangeObserver(
                    database = database,
                    cloudAccountRepository = accountRepo,
                    syncScheduler = scheduler,
                    syncEngine = syncEngine,
                    featureFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to true),
                )

            observer.start(backgroundScope)
            observer.start(backgroundScope)
            accountFlow.value = CloudAccount("acc-1", "dev-1")
            accountFlow.value = null

            verify(exactly = 1) { tracker.addObserver(any()) }
            verify(exactly = 1) { scheduler.schedulePeriodicIfActive() }
            verify(exactly = 1) { tracker.removeObserver(any()) }
            verify(exactly = 1) { scheduler.cancelAll() }
            coVerify(exactly = 1) { syncEngine.clearSyncState() }
        }
}
