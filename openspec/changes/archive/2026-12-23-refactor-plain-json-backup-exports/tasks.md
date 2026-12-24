# Tasks

## 1. Domain & Data Layer
- [x] 1.1 Add `BackupInspection` domain model in `features/backup/domain/model/BackupInspection.kt`
- [x] 1.2 Update `BackupRepository` (`exportJson()`, `inspectBackup(content)`) and `ExportBackupUseCase` (`tempo-backup-YYYYMMDD-HHMM.json`)
- [x] 1.3 Update `BackupRepositoryImpl` with plain JSON export, shared strict `validatePlaintextBackup(json)` pipeline, `inspectBackup(content)`, and legacy `.tempo` envelope decryption on import

## 2. Presentation, Strings & Docs
- [x] 2.1 Delete `ExportPassphraseDialog.kt` and remove `EnterExportPassphrase` / `ExportPassphraseConfirmed` from `SettingsContract`, `BackupSection`, and `SettingsBackupDelegate`
- [x] 2.2 Route `ExportClicked` directly to JSON export + SAF picker and `ImportFilePicked` through `BackupRepository.inspectBackup(content)`
- [x] 2.3 Update SAF import MIME types in `SettingsScreen.kt` to accept `application/json` and `application/octet-stream`
- [x] 2.4 Update/clean `backup_export_*` and `backup_passphrase_*` strings in both `values/strings.xml` and `values-es/strings.xml`
- [x] 2.5 Update `docs/BACKUP_FORMAT.md`, `docs/PRIVACY_POLICY.md`, and `docs/design/privacy-policy-v2-draft.md`

## 3. Verification
- [x] 3.1 Update backup & settings unit tests and add strict validation edge-case tests
- [x] 3.2 Add real-Room `BackupJsonValidationInstrumentedTest` and run it on `Pixel_10` AVD
- [x] 3.3 Run `./gradlew :app:ktlintFormat :app:ktlintCheck :app:detekt :app:lintDebug :app:testDebugUnitTest :app:koverVerifyDebug :app:validateDebugScreenshotTest`
- [x] 3.4 Archive OpenSpec change `refactor-plain-json-backup-exports` and open/merge PR 2
