package com.mandrecode.tempo.features.sync.data.repository

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.SyncStateEntity
import com.mandrecode.tempo.core.data.local.dao.PendingChangeDao
import com.mandrecode.tempo.core.data.local.dao.SyncStateDao
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureKind
import com.mandrecode.tempo.features.sync.domain.model.SyncStatus
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class SyncStatusRepositoryImplTest {
    @Test
    fun givenStateAndPendingCountUpdates_whenObserved_thenEmitsMappedStatusSnapshot() =
        runTest(StandardTestDispatcher()) {
            val stateFlow = MutableStateFlow<SyncStateEntity?>(null)
            val countFlow = MutableStateFlow(0)
            val syncStateDao = mockk<SyncStateDao> { every { observe() } returns stateFlow }
            val pendingDao = mockk<PendingChangeDao> { every { observeCount() } returns countFlow }
            val repo = SyncStatusRepositoryImpl(syncStateDao, pendingDao, TestScope(testScheduler))

            repo.status.test {
                val initial = awaitItem()
                assertThat(initial.status).isEqualTo(SyncStatus.IDLE)
                assertThat(initial.pendingChangeCount).isEqualTo(0)

                stateFlow.value =
                    SyncStateEntity(
                        accountId = "acc-1",
                        status = SyncStateEntity.STATUS_FAILED,
                        lastSuccessfulSyncAt = 1000L,
                        lastAttemptAt = 2000L,
                        lastErrorKind = SyncFailureKind.NETWORK.name,
                        lastErrorCode = null,
                        consecutiveFailures = 3,
                    )
                countFlow.value = 4

                var latest = awaitItem()
                if (latest.pendingChangeCount != 4 || latest.status != SyncStatus.FAILED) {
                    latest = awaitItem()
                }
                assertThat(latest.status).isEqualTo(SyncStatus.FAILED)
                assertThat(latest.lastSuccessfulSyncAt).isEqualTo(Instant.fromEpochMilliseconds(1000L))
                assertThat(latest.lastAttemptAt).isEqualTo(Instant.fromEpochMilliseconds(2000L))
                assertThat(latest.pendingChangeCount).isEqualTo(4)
                assertThat(latest.consecutiveFailures).isEqualTo(3)
                assertThat(latest.lastFailure?.kind).isEqualTo(SyncFailureKind.NETWORK)

                stateFlow.value =
                    SyncStateEntity(
                        accountId = "acc-1",
                        status = "BOGUS",
                        lastErrorKind = "BOGUS_KIND",
                        lastErrorCode = "X",
                    )
                val fallback = awaitItem()
                assertThat(fallback.status).isEqualTo(SyncStatus.IDLE)
                assertThat(fallback.lastFailure?.kind).isEqualTo(SyncFailureKind.UNKNOWN)
                cancelAndIgnoreRemainingEvents()
            }
        }
}
