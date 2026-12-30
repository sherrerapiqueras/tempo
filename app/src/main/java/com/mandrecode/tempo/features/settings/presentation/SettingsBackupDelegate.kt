package com.mandrecode.tempo.features.settings.presentation

import android.net.Uri
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.backup.domain.model.BackupInspection
import com.mandrecode.tempo.features.backup.domain.model.ImportMode
import com.mandrecode.tempo.features.backup.domain.model.ImportOutcome
import com.mandrecode.tempo.features.backup.domain.usecase.ExportBackupUseCase
import com.mandrecode.tempo.features.backup.domain.usecase.ImportBackupUseCase
import com.mandrecode.tempo.features.backup.domain.usecase.InspectBackupUseCase
import com.mandrecode.tempo.infrastructure.backup.BackupFileDataSource
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

/**
 * Owns the Settings Backup flows (export/import) on behalf of [SettingsViewModel]:
 * runs the use cases, tracks in-flight export/import state (including a picked
 * file's content and legacy decryption passphrase while its dialogs are up), and pushes
 * state/effect updates through the [Host].
 */
class SettingsBackupDelegate
    @Inject
    constructor(
        private val exportBackup: ExportBackupUseCase,
        private val importBackup: ImportBackupUseCase,
        private val inspectBackup: InspectBackupUseCase,
        private val backupFileDataSource: BackupFileDataSource,
    ) {
        /** The ViewModel surface that the delegate acts through. */
        data class Host(
            val scope: CoroutineScope,
            val updateState: (transform: (SettingsContract.UiState) -> SettingsContract.UiState) -> Unit,
            val sendEffect: (SettingsContract.UiEffect) -> Unit,
        )

        private var pendingExportPayload: String? = null
        private var pendingImportContent: String? = null

        /**
         * Held as a [CharArray], not a [String]: strings are immutable and can't be wiped from
         * memory, so this is zeroed explicitly via [clearImportPassphrase] as soon as it's no
         * longer needed instead of waiting on the garbage collector.
         */
        private var pendingImportPassphrase: CharArray? = null
        private var pendingImportMode: ImportMode? = null

        /**
         * Tracks the in-flight file read from [handleImportFilePicked] so it can be cancelled —
         * without this, a dialog dismissed while the read is still in progress would get
         * silently resurrected when the read completes afterward and writes a new dialog state.
         */
        private var importReadJob: Job? = null

        /** Handles backup-related events; returns false for events it does not own. */
        fun onEvent(
            event: SettingsContract.UiEvent,
            host: Host,
        ): Boolean {
            when (event) {
                is SettingsContract.UiEvent.ExportClicked -> {
                    handleExportClicked(host)
                }

                is SettingsContract.UiEvent.ExportDestinationPicked -> {
                    handleExportDestinationPicked(event.uri, host)
                }

                is SettingsContract.UiEvent.ExportCancelled -> {
                    pendingExportPayload = null
                }

                is SettingsContract.UiEvent.ImportClicked -> {
                    host.sendEffect(SettingsContract.UiEffect.LaunchImportPicker)
                }

                is SettingsContract.UiEvent.ImportFilePicked -> {
                    handleImportFilePicked(event.uri, host)
                }

                is SettingsContract.UiEvent.ImportPassphraseEntered -> {
                    handleImportPassphraseEntered(event.passphrase, host)
                }

                is SettingsContract.UiEvent.ImportModeChosen -> {
                    handleImportModeChosen(event.mode, host)
                }

                is SettingsContract.UiEvent.BackupDialogDismissed -> {
                    // If a file read is still in flight, cancelling it means neither of its own
                    // updateState calls (success or IOException branch) will ever run — reset
                    // backupInProgress here too, or it would stay stuck true (spinner/disabled UI).
                    importReadJob?.cancel()
                    clearPendingImportState()
                    host.updateState { it.copy(backupDialog = null, backupInProgress = false) }
                }

                else -> {
                    return false
                }
            }
            return true
        }

        private fun handleExportClicked(host: Host) {
            host.scope.launch {
                host.updateState { it.copy(backupInProgress = true) }
                try {
                    val export = exportBackup()
                    pendingExportPayload = export.json
                    host.sendEffect(
                        SettingsContract.UiEffect.LaunchExportPicker(export.suggestedFileName),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    host.sendEffect(
                        SettingsContract.UiEffect.ShowMessage(R.string.backup_export_error),
                    )
                } finally {
                    host.updateState { it.copy(backupInProgress = false) }
                }
            }
        }

        private fun handleExportDestinationPicked(
            uri: Uri,
            host: Host,
        ) {
            val payload = pendingExportPayload
            if (payload == null) {
                host.sendEffect(SettingsContract.UiEffect.ShowMessage(R.string.backup_export_error))
                return
            }
            host.scope.launch {
                host.updateState { it.copy(backupInProgress = true) }
                try {
                    backupFileDataSource.write(uri, payload)
                    // Only clear on success — keeping it on failure lets the user retry (e.g.
                    // pick a different destination) without redoing the whole export flow.
                    pendingExportPayload = null
                    host.sendEffect(exportSuccessMessage(uri))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    host.sendEffect(
                        SettingsContract.UiEffect.ShowMessage(R.string.backup_export_error),
                    )
                } finally {
                    host.updateState { it.copy(backupInProgress = false) }
                }
            }
        }

        private fun handleImportFilePicked(
            uri: Uri,
            host: Host,
        ) {
            importReadJob?.cancel()
            importReadJob =
                host.scope.launch {
                    host.updateState { it.copy(backupInProgress = true) }
                    val content =
                        try {
                            backupFileDataSource.read(uri)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: IOException) {
                            host.updateState {
                                it.copy(
                                    backupInProgress = false,
                                    backupDialog =
                                        SettingsContract.BackupDialog.ImportFailed(
                                            SettingsContract.ImportError.ReadFailed,
                                        ),
                                )
                            }
                            return@launch
                        }
                    val dialog = inspectPickedContent(content)
                    host.updateState { it.copy(backupInProgress = false, backupDialog = dialog) }
                }
        }

        private fun inspectPickedContent(content: String): SettingsContract.BackupDialog =
            when (val inspection = inspectBackup(content)) {
                BackupInspection.ValidPlaintext -> {
                    pendingImportContent = content
                    clearImportPassphrase()
                    pendingImportMode = null
                    SettingsContract.BackupDialog.ChooseImportMode
                }

                BackupInspection.Encrypted -> {
                    pendingImportContent = content
                    clearImportPassphrase()
                    pendingImportMode = null
                    SettingsContract.BackupDialog.EnterImportPassphrase()
                }

                is BackupInspection.UnsupportedVersion -> {
                    clearPendingImportState()
                    SettingsContract.BackupDialog.ImportFailed(
                        SettingsContract.ImportError.UnsupportedVersion(
                            inspection.fileVersion,
                            inspection.maxSupported,
                        ),
                    )
                }

                is BackupInspection.ValidationFailed -> {
                    clearPendingImportState()
                    SettingsContract.BackupDialog.ImportFailed(
                        SettingsContract.ImportError.ValidationFailed(inspection.issues.toImmutableList()),
                    )
                }

                BackupInspection.CorruptFile -> {
                    clearPendingImportState()
                    SettingsContract.BackupDialog.ImportFailed(SettingsContract.ImportError.CorruptFile)
                }
            }

        private fun handleImportPassphraseEntered(
            passphrase: CharArray,
            host: Host,
        ) {
            pendingImportPassphrase = passphrase
            val rememberedMode = pendingImportMode
            if (rememberedMode != null) {
                attemptImport(rememberedMode, host)
            } else {
                host.updateState { it.copy(backupDialog = SettingsContract.BackupDialog.ChooseImportMode) }
            }
        }

        private fun handleImportModeChosen(
            mode: ImportMode,
            host: Host,
        ) {
            pendingImportMode = mode
            attemptImport(mode, host)
        }

        private fun attemptImport(
            mode: ImportMode,
            host: Host,
        ) {
            val content = pendingImportContent ?: return
            val passphrase = pendingImportPassphrase
            host.scope.launch {
                host.updateState { it.copy(backupDialog = null, backupInProgress = true) }
                val dialog =
                    try {
                        val outcome = importBackup(content, mode, passphrase)
                        if (outcome is ImportOutcome.WrongPassphrase) {
                            clearImportPassphrase()
                        } else {
                            clearPendingImportState()
                        }
                        outcome.toDialog()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        clearPendingImportState()
                        SettingsContract.BackupDialog.ImportFailed(
                            SettingsContract.ImportError.Unexpected,
                        )
                    }
                host.updateState { it.copy(backupDialog = dialog, backupInProgress = false) }
            }
        }

        private fun clearPendingImportState() {
            pendingImportContent = null
            clearImportPassphrase()
            pendingImportMode = null
        }

        private fun clearImportPassphrase() {
            pendingImportPassphrase?.fill('\u0000')
            pendingImportPassphrase = null
        }

        /** Names the destination folder when recognizable, e.g. "Exported to Downloads". */
        private fun exportSuccessMessage(uri: Uri): SettingsContract.UiEffect.ShowMessage =
            when (val location = backupFileDataSource.locationLabel(uri)) {
                null -> SettingsContract.UiEffect.ShowMessage(R.string.backup_export_success)
                else -> SettingsContract.UiEffect.ShowMessage(R.string.backup_export_success_at, listOf(location))
            }
    }

private fun ImportOutcome.toDialog(): SettingsContract.BackupDialog =
    when (this) {
        is ImportOutcome.Success -> {
            SettingsContract.BackupDialog.ImportSucceeded(
                imported = summary.totalImported,
                skipped = summary.totalSkipped,
                conflicts = summary.conflicts.toImmutableList(),
            )
        }

        is ImportOutcome.UnsupportedVersion -> {
            SettingsContract.BackupDialog.ImportFailed(
                SettingsContract.ImportError.UnsupportedVersion(fileVersion, maxSupported),
            )
        }

        is ImportOutcome.CorruptFile -> {
            SettingsContract.BackupDialog.ImportFailed(SettingsContract.ImportError.CorruptFile)
        }

        is ImportOutcome.ValidationFailed -> {
            SettingsContract.BackupDialog.ImportFailed(
                SettingsContract.ImportError.ValidationFailed(issues.toImmutableList()),
            )
        }

        is ImportOutcome.WrongPassphrase -> {
            SettingsContract.BackupDialog.EnterImportPassphrase(attemptsFailed = true)
        }
    }
