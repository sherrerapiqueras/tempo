## ADDED Requirements

### Requirement: E2EE Block Store cloud credential transfer
Android SHALL provide a `CloudSecretTransferStore` abstraction backed by Google Play Services Block Store (`com.google.android.gms:play-services-auth-blockstore`) using key `tempo_cloud_account_credential_v1` for cloud account credentials and key `tempo_drive_backup_passphrase_v1` for the opt-in Drive backup passphrase. Cloud account credentials SHALL be mirrored to Block Store on anonymous account creation and every refresh-token rotation, and deleted when cloud credentials are cleared.

#### Scenario: Credential mirrored on creation and refresh rotation
- **WHEN** an anonymous cloud account is created or its refresh token rotates while `isEndToEndEncryptionAvailable()` returns `true`
- **THEN** the updated credential is written to Block Store under `tempo_cloud_account_credential_v1` with `shouldBackupToCloud(true)`

#### Scenario: Credential deleted when cloud account is cleared
- **WHEN** local cloud credentials are cleared due to current-device revocation, rejected refresh (`401`), or explicit account clearing (#293 hook)
- **THEN** `tempo_cloud_account_credential_v1` is deleted from Block Store in addition to clearing `KeystoreCloudCredentialStore`

#### Scenario: Secrets are never logged or written to ordinary preferences
- **WHEN** cloud credentials or backup passphrases are saved, restored, or deleted
- **THEN** secret values are never logged and never persisted in ordinary `SharedPreferences`

### Requirement: Strict E2EE gating and graceful degradation
Before calling `storeBytes` with `shouldBackupToCloud(true)`, Android SHALL check `isEndToEndEncryptionAvailable()`. When E2EE or Block Store is unavailable, Android SHALL NOT store non-E2EE secrets in cloud Block Store, SHALL keep secrets device-local Keystore-wrapped, SHALL NOT block local app functionality, and SHALL report a typed `TransferProtectionStatus` (`E2EE_CLOUD_AVAILABLE`, `LOCAL_ONLY_NO_DEVICE_LOCK`, or `UNAVAILABLE`).

#### Scenario: No device lock prevents cloud Block Store writes
- **WHEN** `isEndToEndEncryptionAvailable()` returns `false`
- **THEN** `storeBytes` is never called for cloud backup, local Keystore storage continues to work, and status reports `LOCAL_ONLY_NO_DEVICE_LOCK`

#### Scenario: Unavailable Play Services degrades gracefully
- **WHEN** Block Store IPC throws `ApiException` or another unavailability error
- **THEN** no exception crashes the app, local functionality continues uninterrupted, and status reports `UNAVAILABLE`

### Requirement: Startup and resume restore-trap handling
When `FeatureFlag.CLOUD_ACCOUNT` is enabled, Android SHALL run a non-blocking `Dispatchers.IO` restore check on startup and resume using local Play Services IPC only (zero Tempo server requests). The check SHALL handle all four states of the 2×2 restore-trap matrix plus a newer-local-token guard.

#### Scenario: Restored credential with empty local database
- **WHEN** local `KeystoreCloudCredentialStore` is empty, Block Store contains a credential, and the local database has no user data
- **THEN** the local credential store is hydrated, `currentAccount` is updated, no local database sync pointers are assumed to exist, and `CloudRestoreState.RestoredWithoutLocalData` is exposed with `driveBackupAvailable` matching `FeatureFlag.DRIVE_BACKUP`

#### Scenario: No credential with existing local database
- **WHEN** neither local storage nor Block Store contains a cloud credential and local user data exists
- **THEN** the app stays cleanly local-only (`CloudRestoreState.LocalOnly`) with local data untouched

#### Scenario: Credential with existing local database
- **WHEN** a cloud credential exists and local user data exists
- **THEN** the app remains in `CloudRestoreState.Active` and mirrors rotated refresh tokens to Block Store when E2EE is available

#### Scenario: No credential with empty local database
- **WHEN** neither local storage nor Block Store contains a cloud credential and the local database is empty
- **THEN** the app remains pure local-only (`CloudRestoreState.LocalOnly`) with zero Tempo server network requests

#### Scenario: Existing local credential is not overwritten by stale Block Store copy
- **WHEN** both local `KeystoreCloudCredentialStore` and Block Store contain credentials
- **THEN** the local credential is preserved and never blindly overwritten by Block Store; if E2EE is available and the local credential has a newer `expiresAt` for the same account and device, the local credential is mirrored back to Block Store

#### Scenario: Disabled cloud feature flag skips restore probe
- **WHEN** `FeatureFlag.CLOUD_ACCOUNT` is disabled
- **THEN** the restore check performs zero Block Store IPC calls, zero database queries, and zero network requests

### Requirement: Cloud Account protection status and recovery UI
Cloud Account settings SHALL display the current `TransferProtectionStatus` (`E2EE_CLOUD_AVAILABLE` confirmation, or a non-blocking notice for `LOCAL_ONLY_NO_DEVICE_LOCK` suggesting setting a device lock or linking Google, or `UNAVAILABLE`). When `restoreState` is `RestoredWithoutLocalData`, Cloud Account settings SHALL display a non-blocking recovery banner offering navigation to Drive Backup restore when `FeatureFlag.DRIVE_BACKUP` is enabled.

#### Scenario: Missing device lock displays non-blocking notice
- **WHEN** `transferProtectionStatus` is `LOCAL_ONLY_NO_DEVICE_LOCK`
- **THEN** Cloud Account settings displays a non-blocking recovery notice suggesting setting a device lock or linking Google while keeping all other actions usable

#### Scenario: Restored without local data offers Drive restore shortcut
- **WHEN** `restoreState` is `RestoredWithoutLocalData` and `driveBackupAvailable` is `true`
- **THEN** Cloud Account settings displays a non-blocking banner with an action to open Drive Backup restore
