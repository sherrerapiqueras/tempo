# Proposal

Originating GitHub issue: #291 (stacked on #290 `feat/290-anonymous-account-auth`).

## Why

Cloud account credentials (#290) are hardware-bound in Android Keystore and excluded from Auto Backup and device-to-device transfer so a new phone never receives an undecryptable blob. Without a secure transfer channel, switching phones or reinstalling orphans an anonymous cloud account (and forces users who opt in to re-type their Drive backup passphrase). Google Play Services Block Store provides an end-to-end encrypted (E2EE) transfer mechanism for small credentials when a device lock is configured.

## What Changes

- Add `com.google.android.gms:play-services-auth-blockstore:16.4.0` to `:app`.
- Introduce `CloudSecretTransferStore` (domain interface) and `BlockStoreCloudSecretTransferStore` (infrastructure implementation backed by a `BlockStoreGateway` seam over Play Services `BlockstoreClient`) managing two distinct keys:
  - `tempo_cloud_account_credential_v1`: automatically mirrored on anonymous account creation and every refresh-token rotation; deleted when cloud credentials are cleared (sign-out/revocation/session expiry hook ready for #293).
  - `tempo_drive_backup_passphrase_v1`: **opt-in ONLY (OFF by default)**, controlled by a preference toggle in Drive Backup settings; toggling OFF deletes the key from Block Store.
- Enforce strict E2EE policy: check `isEndToEndEncryptionAvailable()` before storing with `shouldBackupToCloud(true)`. When E2EE is unavailable (no device lock) or Play Services Block Store is unavailable, never store non-E2EE secrets in cloud Block Store, keep secrets device-local Keystore-wrapped, never block local app functionality, and report `TransferProtectionStatus` (`E2EE_CLOUD_AVAILABLE`, `LOCAL_ONLY_NO_DEVICE_LOCK`, `UNAVAILABLE`).
- Handle the 2×2 restore-trap matrix (plus newer-local-token guard) during a non-blocking `Dispatchers.IO` startup/resume restore check gated behind `FeatureFlag.CLOUD_ACCOUNT`:
  1. Block Store credential present + empty local DB → hydrate local `KeystoreCloudCredentialStore` and expose `CloudRestoreState.RestoredWithoutLocalData` offering Drive backup restore (when `FeatureFlag.DRIVE_BACKUP` is enabled) and a hook for Phase 4 shared-list sync.
  2. No credential + existing local DB → stay cleanly local-only, untouched.
  3. Credential + existing local DB → steady state; mirror rotated refresh tokens to Block Store when E2EE is available.
  4. No credential + empty local DB → pure local-only; Block Store probe is local Play Services IPC only (zero Tempo server requests).
  - Existing local credential + Block Store credential present → never overwrite local credential blindly (preserve newer local rotated token).
- Update Cloud Account settings UI to show Block Store transfer protection status (with a non-blocking notice when no device lock is set or Block Store is unavailable) and a non-blocking restored-without-local-data card with a shortcut to Drive Backup restore when available.
- Update Drive Backup settings UI with an opt-in toggle ("Save backup passphrase for device transfer", OFF by default) gated behind `FeatureFlag.CLOUD_ACCOUNT`, disabled with an explanation when E2EE is unavailable.
- Update `docs/design/drive-backup-key-model.md` and `docs/agents/TECH_STACK.md`.

### Non-goals

- No changes to `:backend` or the OpenAPI contract.
- No automatic Drive backup restore or automatic cloud account creation on startup.
- No Google sign-in / account linking (#292) or explicit account deletion UI (#293) beyond keeping the credential-clearing hook ready.
- No Phase 4 shared-list sync implementation beyond exposing the `RestoredWithoutLocalData` state hook.

## Capabilities

### New Capabilities

(none — requirements extend existing `android-cloud-account` and `drive-backup` specs)

### Modified Capabilities

- `android-cloud-account`: Add E2EE Block Store credential transfer protection, strict E2EE gating with typed `TransferProtectionStatus`, startup/resume 2×2 restore-trap handling with newer-local-token guard, and Cloud Account settings UI for protection status and restored-without-local-data recovery.
- `drive-backup`: Add optional, OFF-by-default opt-in toggle to additionally carry the Drive backup passphrase in E2EE Block Store while preserving the zero-knowledge passphrase model.

## Impact

- `:app` dependency: `com.google.android.gms:play-services-auth-blockstore:16.4.0`.
- New domain/infrastructure classes in `features/cloud/domain/`, `features/backup/domain/`, and `infrastructure/cloud/`.
- Updated `CloudAccountRepositoryImpl`, `DriveBackupSettings`, `SharedPrefsDriveBackupPreferences`, `DriveBackupUseCases`, `SettingsDriveBackupDelegate`, `CloudAccountViewModel`, `CloudAccountContent`, `DriveBackupScreen`, `TempoApp`, `MainActivity`.
- Localized strings in `app/src/main/res/values/strings.xml` and `app/src/main/res/values-es/strings.xml`.
- Docs: `docs/agents/TECH_STACK.md`, `docs/design/drive-backup-key-model.md`.
