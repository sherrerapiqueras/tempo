# Proposal

Related issue: [#637](https://github.com/sherrerapiqueras/tempo/issues/637)

## Why

Tempo's scheduled Google Drive backup and restore feature (`#306`, `#307`) remained gated behind `FeatureFlag.DRIVE_BACKUP` pending Google OAuth consent screen verification. The product direction retires scheduled Google Drive backup in favor of OS-delegated device backup/transfer and keeps manual encrypted `.tempo` export/import for explicit user-controlled backups. Removing the dead Drive backup stack eliminates unnecessary OAuth/WorkManager/Play Services Auth surface area while keeping optional Tempo Cloud accounts (`#290`–`#293`) and Block Store E2EE credential transfer (`#291`) intact.

## What Changes

- Delete all scheduled Google Drive backup and restore code: DI module, domain models/repositories/scheduler/use cases, `DriveRestoreDialogs` / `DriveRestoreFlow`, Settings Drive backup screen/dialogs/delegate, `infrastructure/backup/drive/*`, debug previews, unit tests, and instrumented tests.
- Extract `HasLocalDataUseCase` (still used by `CloudAccountRepositoryImpl` and `CloudSecretReconciler`) into its own file `HasLocalDataUseCase.kt` before deleting `DriveRestoreUseCases.kt`.
- Keep manual encrypted `.tempo` export/import completely intact (`ExportBackupUseCase`, `ImportBackupUseCase`, `BackupRepository*`, `BackupEncryptionService`, `SettingsBackupDelegate`, `BackupSection` export/import rows, `ExportPassphraseDialog`, `ImportPassphraseDialog`, `ImportModeDialog`).
- Remove `FeatureFlag.DRIVE_BACKUP` from `FeatureFlag`, `BuildFeatureFlags`, `app/build.gradle.kts` (`featureFlags` registry and Kover Drive exclusions), and associated previews/tests. Keep `FeatureFlag.CLOUD_ACCOUNT` untouched.
- Remove the opt-in Drive backup passphrase toggle and `tempo_drive_backup_passphrase_v1` handling from `CloudSecretTransferStore`, `BlockStoreCloudSecretTransferStore`, `CloudSecretReconciler`, `CloudRestoreState`, and `CloudAccount*` UI/ViewModel/Contract/Screen/previews/tests, keeping Block Store E2EE strictly for optional Tempo Cloud credentials (`#291`).
- Remove unused `libs.play.services.auth` dependency (only `GoogleDriveAuthorization` used `com.google.android.gms.auth.api.identity.*` and `common.api.*`), while keeping `play-services-auth-blockstore`, `androidx-credentials`, `androidx-credentials-play-services-auth`, and `googleid`.
- Remove Drive backup/restore strings from `values/strings.xml` and `values-es/strings.xml` (replacing `drive_backup_just_now` used by `CloudAccountContent` with `cloud_account_just_now` and updating the delete-account disclosure string).
- Update `AndroidManifest.xml` `INTERNET` comment (now for optional Tempo Cloud accounts/sync `#290`–`#293`), note legacy residue exclusions in `backup_rules.xml` / `data_extraction_rules.xml` (without modifying database/attachment rules owned by `#638`), and update privacy/sync/tech docs.

**Non-goals**

- Changing `TempoDatabase.kt`, `DatabaseEncryptionMigrator.kt`, or database/attachment backup rules (belongs to `#638`).
- Touching `backend/`, `docs/ROADMAP.md`, or `openspec/changes/feat-291-block-store-cloud-secrets/`.
- Changing manual `.tempo` export/import format, encryption, or UI behavior.
- Removing `FeatureFlag.CLOUD_ACCOUNT` or Block Store E2EE credential transfer for Tempo Cloud accounts.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `drive-backup`: all requirements removed (feature retired).
- `drive-restore`: all requirements removed (feature retired).
- `feature-flags`: update scenarios that referenced `DRIVE_BACKUP` to use `CLOUD_ACCOUNT`.
- `android-cloud-account`: remove Drive backup passphrase wording from the account deletion requirement.

## Impact

- **Build & dependencies:** `app/build.gradle.kts`, `gradle/libs.versions.toml` (`play-services-auth` removed).
- **DI & manifest:** `DriveBackupModule.kt` deleted; `AndroidManifest.xml`, `backup_rules.xml`, `data_extraction_rules.xml` comments updated.
- **Features:** `features/backup/` (Drive files deleted, `HasLocalDataUseCase.kt` extracted), `features/cloud/` (Drive passphrase & Drive restore banner action removed), `features/onboarding/` (Drive restore offer removed), `features/settings/` (Drive backup page/delegate/dialogs/flag removed).
- **Infrastructure:** `infrastructure/backup/drive/` deleted; `BlockStoreCloudSecretTransferStore.kt` scoped strictly to cloud credentials.
- **Resources & docs:** `values/strings.xml`, `values-es/strings.xml`, privacy/sync/key-model/scope/tech-stack/index docs.
