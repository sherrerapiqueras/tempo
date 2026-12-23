package com.mandrecode.tempo.features.cloud.domain.model

/**
 * Outcome of the local-only cloud secret restore check (#291).
 *
 * Models the 2×2 restore-trap matrix across cloud credential presence and local database data:
 * - [RestoredWithoutLocalData]: Block Store credential hydrated local storage, but local DB is empty.
 * - [LocalOnly]: no cloud credential exists (with or without local DB data).
 * - [Active]: cloud credential exists alongside existing local DB data.
 * - [Unknown]: restore check has not completed yet or `FeatureFlag.CLOUD_ACCOUNT` is disabled.
 */
sealed interface CloudRestoreState {
    data object Unknown : CloudRestoreState

    data object LocalOnly : CloudRestoreState

    data object Active : CloudRestoreState

    /**
     * Hydrated after a device transfer or reinstall onto an empty database.
     *
     * No local database sync pointers are assumed to exist. [driveBackupAvailable] reflects
     * `FeatureFlag.DRIVE_BACKUP` so the UI can offer Drive restore; Phase 4 shared-list sync can
     * hook into this state directly without guessing about local DB state.
     */
    data class RestoredWithoutLocalData(
        val account: CloudAccount,
        val driveBackupAvailable: Boolean,
    ) : CloudRestoreState
}
