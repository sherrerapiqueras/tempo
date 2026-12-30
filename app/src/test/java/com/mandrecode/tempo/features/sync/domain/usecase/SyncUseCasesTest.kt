package com.mandrecode.tempo.features.sync.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.sync.domain.model.SyncRunResult
import com.mandrecode.tempo.features.sync.domain.model.SyncStatus
import com.mandrecode.tempo.features.sync.domain.model.SyncStatusSnapshot
import com.mandrecode.tempo.features.sync.domain.model.SyncTrigger
import com.mandrecode.tempo.features.sync.domain.repository.SyncEngine
import com.mandrecode.tempo.features.sync.domain.repository.SyncStatusRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SyncUseCasesTest {
    @Test
    fun `observeSyncStatus exposes repository StateFlow`() {
        val state = MutableStateFlow(SyncStatusSnapshot(status = SyncStatus.SYNCING))
        val repo =
            mockk<SyncStatusRepository> {
                every { status } returns state
            }

        assertThat(ObserveSyncStatusUseCase(repo)()).isSameInstanceAs(state)
    }

    @Test
    fun `requestManualSync calls syncNow with MANUAL trigger`() =
        runTest {
            val engine =
                mockk<SyncEngine> {
                    coEvery { syncNow(SyncTrigger.MANUAL) } returns SyncRunResult.Success
                }

            val result = RequestManualSyncUseCase(engine)()

            assertThat(result).isEqualTo(SyncRunResult.Success)
            coVerify(exactly = 1) { engine.syncNow(SyncTrigger.MANUAL) }
        }
}
