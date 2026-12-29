package com.mandrecode.tempo.features.sync.domain.model

/** Outcome of a single sync cycle used by WorkManager and callers (#294). */
sealed interface SyncRunResult {
    data object Success : SyncRunResult

    data object Skipped : SyncRunResult

    data class RetryableFailure(
        val failure: SyncFailureInfo,
    ) : SyncRunResult

    data class PermanentFailure(
        val failure: SyncFailureInfo,
    ) : SyncRunResult
}
