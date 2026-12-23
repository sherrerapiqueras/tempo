# Design

## Context

Issue #290 delivered opt-in anonymous cloud accounts backed by `KeystoreCloudCredentialStore` (`tempo_cloud_secret_prefs`, excluded from Auto Backup and device transfer). Issue #305/#306/#307 delivered scheduled Google Drive backups encrypted with a user-chosen passphrase stored in `KeystoreBackupPassphraseStore` (`tempo_backup_secret_prefs`, also excluded from Auto Backup and device transfer).

## Architecture

### Layer Boundaries

- **Domain (`features/cloud/domain/`) — pure Kotlin, zero `android.*` imports**:
  - `model/TransferProtectionStatus.kt`: `E2EE_CLOUD_AVAILABLE`, `LOCAL_ONLY_NO_DEVICE_LOCK`, `UNAVAILABLE`.
  - `model/CloudRestoreState.kt`: `Unknown`, `LocalOnly`, `Active`, `RestoredWithoutLocalData(account, driveBackupAvailable)`.
  - `repository/CloudSecretTransferStore.kt`: contract for both keys (`CLOUD_ACCOUNT_CREDENTIAL_KEY = "tempo_cloud_account_credential_v1"`, `DRIVE_BACKUP_PASSPHRASE_KEY = "tempo_drive_backup_passphrase_v1"`).
  - `usecase/ObserveCloudRestoreStateUseCase.kt`, `usecase/ObserveTransferProtectionStatusUseCase.kt`, `usecase/RefreshTransferProtectionStatusUseCase.kt`.
  - Extended `CloudAccountRepository` with `restoreState`, `transferProtectionStatus`, `checkSecretRestore()`, `refreshTransferProtectionStatus()`, and `clearCloudAccount()` (hook for #293).
- **Backup Domain (`features/backup/domain/`)**:
  - `DriveBackupSettings` gains `transferPassphraseInBlockStore: Boolean = false`.
  - `EnableDriveBackupUseCase`, `ChangeBackupPassphraseUseCase`, and `DisableDriveBackupUseCase` coordinate with `CloudSecretTransferStore` strictly based on that opt-in flag (and always delete on disable).
  - `SetDrivePassphraseTransferUseCase` toggles the preference after checking E2EE availability and saving/deleting the Block Store entry.
- **Infrastructure (`infrastructure/cloud/`)**:
  - `BlockStoreGateway`: minimal coroutine seam over Play Services `BlockstoreClient` (`isEndToEndEncryptionAvailable`, `storeBytes`, `retrieveBytes`, `deleteBytes`).
  - `PlayServicesBlockStoreGateway`: real GMS implementation using `Blockstore.getClient(context)` and `kotlinx-coroutines-play-services` `await()`. Excluded from Kover (pure SDK IPC glue, like `AndroidCloudKeyProvider`).
  - `BlockStoreCloudSecretTransferStore`: implements strict E2EE policy, JSON serialization via existing `CloudAccountMapper` (`toDto()`/`toCredential()`), UTF-8 passphrase encoding with zeroed temporary byte arrays, and graceful error handling (rethrows `CancellationException`, catches `ApiException`/`Exception` without logging secrets).
- **DI (`core/di/CloudAccountModule.kt`)**:
  - Binds `BlockStoreGateway -> PlayServicesBlockStoreGateway` and `CloudSecretTransferStore -> BlockStoreCloudSecretTransferStore`.

### Startup / Resume Restore Check

- `TempoApp.onCreate()` triggers `cloudAccountRepository.get().checkSecretRestore()` inside `applicationScope.launch` (on `Dispatchers.IO`), AFTER `databaseWarmupSignal.markReady()`, gated by `FeatureFlag.CLOUD_ACCOUNT`.
- `MainActivity.onResume()` triggers the same check on `ioDispatcher` after `databaseWarmupSignal.isReady.first { it }` when `FeatureFlag.CLOUD_ACCOUNT` is enabled, so returning from Android Settings after enabling a device lock updates `transferProtectionStatus`.
- `CloudAccountRepositoryImpl.checkSecretRestore()` serializes calls with a `Mutex`, never performs network traffic, and implements the full 2×2 matrix + newer-local-token guard using `HasLocalDataUseCase` (reusing `CategoryDao.hasUserData`).

### UI & Adaptability

- Both Cloud Account and Drive Backup settings pages use single-column scrollable lists inside `SettingsPageScaffold`, which applies floating-rail clearance and content-width constraints across compact, medium, and expanded window size classes. Behaviour is identical across window size classes.
- `CloudAccountContent`:
  - Renders a protection-status row/notice card reflecting `TransferProtectionStatus`.
  - Renders a non-blocking `RestoredWithoutLocalData` banner with a "Restore from Google Drive" action when `driveBackupAvailable` is `true` (routed inside `SettingsScaffold` to `SettingsPage.DRIVE_BACKUP`).
- `DriveBackupScreenContent`:
  - Inside the Passphrase section (when `uiState.isCloudAccountAvailable` is `true`), renders a `SettingsSwitchItem` for "Save backup passphrase for device transfer", OFF by default, disabled with explanation when `transferProtectionStatus != E2EE_CLOUD_AVAILABLE`.
- All new strings are localized in both `values/strings.xml` and `values-es/strings.xml`. Previews live under `src/debug/` only.

### Privacy & Security

- Secrets are never logged and never written to ordinary `SharedPreferences`.
- `storeBytes(..., shouldBackupToCloud = true)` is ONLY ever called after `isEndToEndEncryptionAvailable()` returns `true` for the current operation.
- When `isEndToEndEncryptionAvailable()` returns `false`, we do NOT call `storeBytes` with `shouldBackupToCloud = false` either — credentials stay purely in hardware-bound `KeystoreCloudCredentialStore` / `KeystoreBackupPassphraseStore`.
- Temporary plaintext `ByteArray` and `CharArray` buffers are zeroed in `finally` blocks.

## Alternatives Considered

- **Storing credentials with `shouldBackupToCloud = false` when no lock screen is set**: rejected because local-only Keystore storage already covers that case with stronger hardware binding and zero redundant secret copies.
- **Unconditionally copying the Drive backup passphrase to Block Store**: rejected to preserve the #305 zero-knowledge passphrase model; Block Store transfer is strictly opt-in and OFF by default.
