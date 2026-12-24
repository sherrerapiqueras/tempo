# Design

## Key Decisions

1. **Preserve `HasLocalDataUseCase`:** It currently resides inside `DriveRestoreUseCases.kt` and is injected into `CloudAccountRepositoryImpl` and `CloudSecretReconciler`. Extracting it to `features/backup/domain/usecase/HasLocalDataUseCase.kt` keeps the dependency intact without retaining any Drive restore code.
2. **Scope `CloudSecretTransferStore` strictly to `#291` cloud credentials:** Remove `DRIVE_BACKUP_PASSPHRASE_KEY`, `saveDriveBackupPassphrase`, `readDriveBackupPassphrase`, and `deleteDriveBackupPassphrase` (plus unused UTF-8 `CharArray` encode/decode helpers) from `CloudSecretTransferStore` and `BlockStoreCloudSecretTransferStore`.
3. **Simplify `CloudRestoreState.RestoredWithoutLocalData`:** Drop `driveBackupAvailable` and remove the "Restore from Google Drive" action/effect (`OpenDriveRestoreClicked`, `NavigateToDriveBackup`, `onOpenDriveBackup`). The banner continues to inform the user their cloud account restored onto an empty local database.
4. **Move `FakeCloudSecretTransferStore` to cloud test fakes:** `CloudAccountTestFakes.kt` previously imported `FakeCloudSecretTransferStore` from `DriveBackupFakes.kt`. Placing the trimmed fake directly in `CloudAccountTestFakes.kt` lets us delete `DriveBackupFakes.kt` cleanly.
5. **Remove `play-services-auth` only:** Only `GoogleDriveAuthorization.kt` imported `com.google.android.gms.auth.api.identity.*` and `com.google.android.gms.common.api.*`. Keep `play-services-auth-blockstore`, `androidx-credentials`, `androidx-credentials-play-services-auth`, and `googleid` for `#291`/`#292`.
6. **Leave legacy preference exclusions as comments:** Keeping `exclude` entries for `tempo_backup_secret_prefs.xml` and `drive_backup_prefs.xml` in `backup_rules.xml` and `data_extraction_rules.xml` is harmless and prevents stale residue from earlier installs/debug builds from transferring. Database and attachment rules are intentionally untouched (`#638`).
7. **Replace shared `drive_backup_just_now` string:** `CloudAccountContent.kt` used `R.string.drive_backup_just_now`; replace it with `R.string.cloud_account_just_now` in both `en` and `es` string resources so zero `drive_backup_*` strings remain.
8. **Docs retirement:** Add prominent retired notices to `docs/design/drive-backup-key-model.md`, `docs/design/google-drive-backup-scopes.md`, and `docs/implementation/google-drive-setup.md` pointing to `docs/ROADMAP.md` and `#637`, and update active docs (`sync-boundary.md`, `privacy-and-data-protection.md`, `privacy-policy-v2-draft.md`, `PRIVACY_POLICY.md`, `BACKUP_FORMAT.md`, `docs/agents/TECH_STACK.md`, `docs/README.md`).

## Adaptability

- **Settings, Cloud Account, and Onboarding** keep their existing adaptive layouts across compact, medium, and expanded window sizes. Removing the Drive backup row/page and the Onboarding welcome restore offer simplifies those screens without altering any window-size-class branching (`currentWindowAdaptiveInfo()`), floating rail behavior, or content-width constraints.
- On the Onboarding welcome page, the existing `gap()` spacer remains in place so the logo, title, and tagline stay centered across compact, medium, and expanded heights.

## Data & Security Invariants

- Manual encrypted `.tempo` export/import (`ExportBackupUseCase`, `ImportBackupUseCase`, `BackupEncryptionService`) is untouched.
- Cloud credential storage in `KeystoreCloudCredentialStore` and strict E2EE gating in `BlockStoreCloudSecretTransferStore` (`isEndToEndEncryptionAvailable()` before `shouldBackupToCloud = true`) are unchanged.
- `detekt-baseline.xml` contains zero Drive backup entries and must not grow beyond 155.
