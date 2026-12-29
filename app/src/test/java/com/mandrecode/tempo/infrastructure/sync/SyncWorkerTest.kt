package com.mandrecode.tempo.infrastructure.sync

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureInfo
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureKind
import com.mandrecode.tempo.features.sync.domain.model.SyncRunResult
import com.mandrecode.tempo.features.sync.domain.model.SyncTrigger
import com.mandrecode.tempo.features.sync.domain.repository.SyncEngine
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SyncWorkerTest {
    private val context = mockk<Context>(relaxed = true)
    private val syncEngine = mockk<SyncEngine>(relaxed = true)

    private fun worker(
        attempt: Int = 0,
        trigger: SyncTrigger = SyncTrigger.LOCAL_CHANGE,
    ): SyncWorker {
        val params =
            mockk<WorkerParameters>(relaxed = true) {
                every { runAttemptCount } returns attempt
                every { inputData } returns workDataOf(SyncWorker.KEY_TRIGGER to trigger.name)
            }
        return SyncWorker(context, params, syncEngine)
    }

    @Test
    fun givenSuccessOrSkipped_whenDoWorkRuns_thenReturnsSuccess() =
        runTest {
            coEvery { syncEngine.syncNow(SyncTrigger.LOCAL_CHANGE) } returns SyncRunResult.Success
            assertThat(worker().doWork()).isEqualTo(ListenableWorker.Result.success())

            coEvery { syncEngine.syncNow(SyncTrigger.PERIODIC) } returns SyncRunResult.Skipped
            assertThat(worker(trigger = SyncTrigger.PERIODIC).doWork()).isEqualTo(ListenableWorker.Result.success())
            coVerify { syncEngine.syncNow(SyncTrigger.LOCAL_CHANGE) }
            coVerify { syncEngine.syncNow(SyncTrigger.PERIODIC) }
        }

    @Test
    fun givenRetryableFailure_whenUnderAndAtAttemptCap_thenRetriesThenFails() =
        runTest {
            coEvery { syncEngine.syncNow(any()) } returns
                SyncRunResult.RetryableFailure(SyncFailureInfo(SyncFailureKind.NETWORK))

            assertThat(worker(attempt = 0).doWork()).isEqualTo(ListenableWorker.Result.retry())
            assertThat(worker(attempt = SyncWorker.MAX_ATTEMPTS).doWork()).isEqualTo(ListenableWorker.Result.failure())
        }

    @Test
    fun givenPermanentFailure_whenDoWorkRuns_thenReturnsFailureWithoutRetrying() =
        runTest {
            coEvery { syncEngine.syncNow(any()) } returns
                SyncRunResult.PermanentFailure(SyncFailureInfo(SyncFailureKind.AUTH, "UNAUTHORIZED"))

            assertThat(worker(attempt = 0).doWork()).isEqualTo(ListenableWorker.Result.failure())
        }

    @Test
    fun givenUnexpectedException_whenDoWorkRuns_thenRetriesUnderCapAndFailsAtCap() =
        runTest {
            coEvery { syncEngine.syncNow(any()) } throws IllegalStateException("boom")

            assertThat(worker(attempt = 0).doWork()).isEqualTo(ListenableWorker.Result.retry())
            assertThat(worker(attempt = SyncWorker.MAX_ATTEMPTS).doWork()).isEqualTo(ListenableWorker.Result.failure())
        }
}
