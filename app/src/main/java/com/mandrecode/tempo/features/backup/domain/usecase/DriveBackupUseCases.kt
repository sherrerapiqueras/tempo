package com.mandrecode.tempo.features.backup.domain.usecase

import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.backup.domain.model.BackupFrequency
import com.mandrecode.tempo.features.backup.domain.model.DriveBackupSettings
import com.mandrecode.tempo.features.backup.domain.model.TransferPassphraseResult
import com.mandrecode.tempo.features.backup.domain.repository.BackupPassphraseStore
import com.mandrecode.tempo.features.backup.domain.repository.DriveBackupPreferences
import com.mandrecode.tempo.features.backup.domain.scheduler.DriveBackupScheduler
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.cloud.domain.repository.CloudSecretTransferStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Outcome of checking a passphrase typed twice. */
enum class PassphraseCheck {
    OK,
    EMPTY,
    MISMATCH,
}

/** The same rule as manual export: not empty, and both entries equal. */
fun checkPassphrase(
    passphrase: CharArray,
    confirmation: CharArray,
): PassphraseCheck =
    when {
        passphrase.isEmpty() -> PassphraseCheck.EMPTY
        !passphrase.contentEquals(confirmation) -> PassphraseCheck.MISMATCH
        else -> PassphraseCheck.OK
    }

/**
 * Turns Drive backup on (#306): stores the backup passphrase (#305), schedules backups and takes
 * the first one now. Drive authorisation is granted beforehand, interactively, by the caller.
 * Both arrays are zeroed before returning.
 *
 * The passphrase is NOT written to Block Store unless the user has explicitly opted in via
 * [DriveBackupSettings.transferPassphraseInBlockStore] (OFF by default, #291).
 */
class EnableDriveBackupUseCase
    @Inject
    constructor(
        private val passphraseStore: BackupPassphraseStore,
        private val preferences: DriveBackupPreferences,
        private val scheduler: DriveBackupScheduler,
        private val secretTransferStore: CloudSecretTransferStore,
    ) {
        suspend operator fun invoke(
            passphrase: CharArray,
            confirmation: CharArray,
        ): PassphraseCheck =
            try {
                checkPassphrase(passphrase, confirmation).also { check ->
                    if (check == PassphraseCheck.OK) turnOn(passphrase)
                }
            } finally {
                passphrase.fill('\u0000')
                confirmation.fill('\u0000')
            }

        /**
         * All or nothing: if storing the passphrase or scheduling fails part-way, backup is put back
         * the way it was, so a caller reporting "backup wasn't changed" is telling the truth.
         */
        private suspend fun turnOn(passphrase: CharArray) {
            val before = preferences.settings.value
            var done = false
            var savedToBlockStore = false
            try {
                passphraseStore.save(passphrase)
                val settings =
                    if (before.transferPassphraseInBlockStore) {
                        savedToBlockStore = true
                        val transferStatus = secretTransferStore.saveDriveBackupPassphrase(passphrase)
                        if (transferStatus == TransferProtectionStatus.E2EE_CLOUD_AVAILABLE) {
                            before.copy(enabled = true)
                        } else {
                            secretTransferStore.deleteDriveBackupPassphrase()
                            savedToBlockStore = false
                            before.copy(enabled = true, transferPassphraseInBlockStore = false)
                        }
                    } else {
                        before.copy(enabled = true)
                    }
                // Whatever failed before backup was turned off is not this setup's problem.
                preferences.clearFailure()
                preferences.updateSettings(settings)
                scheduler.sync(settings)
                done = true
                scheduler.tryRunNow(settings)
            } finally {
                if (!done) rollBack(before, savedToBlockStore)
            }
        }

        private suspend fun rollBack(
            before: DriveBackupSettings,
            savedToBlockStore: Boolean,
        ) {
            preferences.updateSettings(before)
            runCatching { scheduler.sync(before) }
            if (!before.enabled) runCatching { passphraseStore.clear() }
            if (savedToBlockStore) {
                withContext(NonCancellable) {
                    try {
                        secretTransferStore.deleteDriveBackupPassphrase()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (
                        @Suppress("TooGenericExceptionCaught") _: Exception,
                    ) {
                        // Best-effort rollback cleanup must not mask the original failure.
                    }
                }
            }
        }
    }

/**
 * Asks for a backup now, if it can. The scheduled backups are what matter; failing to queue an
 * extra one right away must not undo, or misreport, a change that has already been made.
 */
private fun DriveBackupScheduler.tryRunNow(settings: DriveBackupSettings) {
    runCatching { runNow(settings) }
}

/**
 * Replaces the backup passphrase (#305): later backups use it, and one is taken now so the newest
 * backup already does. Also how a passphrase that can no longer be read is set again.
 *
 * Mirrors to E2EE Block Store only when [DriveBackupSettings.transferPassphraseInBlockStore] is ON (#291).
 */
class ChangeBackupPassphraseUseCase
    @Inject
    constructor(
        private val passphraseStore: BackupPassphraseStore,
        private val preferences: DriveBackupPreferences,
        private val scheduler: DriveBackupScheduler,
        private val secretTransferStore: CloudSecretTransferStore,
    ) {
        suspend operator fun invoke(
            passphrase: CharArray,
            confirmation: CharArray,
        ): PassphraseCheck =
            try {
                checkPassphrase(passphrase, confirmation).also { check ->
                    if (check == PassphraseCheck.OK) {
                        passphraseStore.save(passphrase)
                        val currentSettings = preferences.settings.value
                        if (currentSettings.transferPassphraseInBlockStore) {
                            val status = secretTransferStore.saveDriveBackupPassphrase(passphrase)
                            if (status != TransferProtectionStatus.E2EE_CLOUD_AVAILABLE) {
                                secretTransferStore.deleteDriveBackupPassphrase()
                                preferences.updateSettings(currentSettings.copy(transferPassphraseInBlockStore = false))
                            }
                        }
                        // Setting it again is the fix for an unreadable passphrase.
                        preferences.clearFailure()
                        scheduler.tryRunNow(preferences.settings.value)
                    }
                }
            } finally {
                passphrase.fill('\u0000')
                confirmation.fill('\u0000')
            }
    }

/**
 * Turns Drive backup off (#306): no more backups, and the passphrase is forgotten on this device
 * and deleted from Block Store (#291). Backups already in Drive stay there.
 */
class DisableDriveBackupUseCase
    @Inject
    constructor(
        private val passphraseStore: BackupPassphraseStore,
        private val preferences: DriveBackupPreferences,
        private val scheduler: DriveBackupScheduler,
        private val secretTransferStore: CloudSecretTransferStore,
        private val featureFlags: FeatureFlags,
    ) {
        suspend operator fun invoke() {
            val settings =
                preferences.settings.value.copy(
                    enabled = false,
                    transferPassphraseInBlockStore = false,
                )
            preferences.updateSettings(settings)
            scheduler.sync(settings)
            passphraseStore.clear()
            if (featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)) {
                secretTransferStore.deleteDriveBackupPassphrase()
            }
        }
    }

/**
 * Enables or disables opt-in E2EE Block Store mirroring of the Drive backup passphrase (#291).
 *
 * - Turning ON checks E2EE availability first; never writes non-E2EE passphrases to cloud Block Store.
 * - Turning OFF resets the preference and deletes `tempo_drive_backup_passphrase_v1` from Block Store.
 */
class SetDrivePassphraseTransferUseCase
    @Inject
    constructor(
        private val passphraseStore: BackupPassphraseStore,
        private val preferences: DriveBackupPreferences,
        private val secretTransferStore: CloudSecretTransferStore,
    ) {
        suspend operator fun invoke(enabled: Boolean): TransferPassphraseResult {
            val current = preferences.settings.value
            return if (!enabled) {
                preferences.updateSettings(current.copy(transferPassphraseInBlockStore = false))
                secretTransferStore.deleteDriveBackupPassphrase()
                TransferPassphraseResult.Disabled
            } else {
                enableTransfer(current)
            }
        }

        private suspend fun enableTransfer(current: DriveBackupSettings): TransferPassphraseResult {
            val protection = secretTransferStore.checkProtectionStatus()
            val passphrase =
                if (protection == TransferProtectionStatus.E2EE_CLOUD_AVAILABLE) passphraseStore.read() else null
            return when {
                protection != TransferProtectionStatus.E2EE_CLOUD_AVAILABLE -> {
                    TransferPassphraseResult.Unavailable(protection)
                }

                passphrase == null -> {
                    TransferPassphraseResult.PassphraseMissing
                }

                else -> {
                    saveAndEnable(current, passphrase)
                }
            }
        }

        private suspend fun saveAndEnable(
            current: DriveBackupSettings,
            passphrase: CharArray,
        ): TransferPassphraseResult =
            try {
                val saveStatus = secretTransferStore.saveDriveBackupPassphrase(passphrase)
                if (saveStatus == TransferProtectionStatus.E2EE_CLOUD_AVAILABLE) {
                    preferences.updateSettings(current.copy(transferPassphraseInBlockStore = true))
                    TransferPassphraseResult.Enabled
                } else {
                    TransferPassphraseResult.Unavailable(saveStatus)
                }
            } finally {
                passphrase.fill('\u0000')
            }
    }

/** Changes how often and on which networks Drive backups run (#306). */
class UpdateDriveBackupScheduleUseCase
    @Inject
    constructor(
        private val preferences: DriveBackupPreferences,
        private val scheduler: DriveBackupScheduler,
    ) {
        operator fun invoke(
            frequency: BackupFrequency = preferences.settings.value.frequency,
            unmeteredOnly: Boolean = preferences.settings.value.unmeteredOnly,
        ) {
            val current = preferences.settings.value
            val settings = current.copy(frequency = frequency, unmeteredOnly = unmeteredOnly)
            // Tapping the chip that is already selected changes nothing: don't reschedule for it.
            if (settings == current) return
            preferences.updateSettings(settings)
            scheduler.sync(settings)
        }
    }

/** Runs one Drive backup now, from Settings (#306). */
class RunDriveBackupNowUseCase
    @Inject
    constructor(
        private val preferences: DriveBackupPreferences,
        private val scheduler: DriveBackupScheduler,
    ) {
        operator fun invoke() {
            scheduler.runNow(preferences.settings.value)
        }
    }
