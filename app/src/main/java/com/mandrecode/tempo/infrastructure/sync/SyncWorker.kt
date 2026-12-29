package com.mandrecode.tempo.infrastructure.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.mandrecode.tempo.features.sync.domain.model.SyncRunResult
import com.mandrecode.tempo.features.sync.domain.model.SyncTrigger
import com.mandrecode.tempo.features.sync.domain.repository.SyncEngine
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/**
 * WorkManager entry point for milestone 2.0 delta sync (#294).
 *
 * Maps transient failures to `Result.retry()` up to [MAX_ATTEMPTS] and stops retrying immediately
 * on permanent rejections or revoked sessions.
 */
@HiltWorker
class SyncWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted workerParams: WorkerParameters,
        private val syncEngine: SyncEngine,
    ) : CoroutineWorker(appContext, workerParams) {
        override suspend fun doWork(): Result {
            val trigger =
                inputData
                    .getString(KEY_TRIGGER)
                    ?.let { raw -> runCatching { SyncTrigger.valueOf(raw) }.getOrNull() }
                    ?: SyncTrigger.PERIODIC
            return try {
                when (syncEngine.syncNow(trigger)) {
                    SyncRunResult.Success,
                    SyncRunResult.Skipped,
                    -> {
                        Result.success()
                    }

                    is SyncRunResult.RetryableFailure -> {
                        if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
                    }

                    is SyncRunResult.PermanentFailure -> {
                        Result.failure()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught") _: Exception,
            ) {
                if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
            }
        }

        companion object {
            const val KEY_TRIGGER = "sync_trigger"
            const val MAX_ATTEMPTS = 5
        }
    }
