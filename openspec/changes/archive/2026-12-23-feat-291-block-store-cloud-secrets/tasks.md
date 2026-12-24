# Tasks

## 1. Dependencies & Documentation
- [x] 1.1 Add `com.google.android.gms:play-services-auth-blockstore:16.4.0` to `gradle/libs.versions.toml` and `app/build.gradle.kts` (plus Kover exclusion for `PlayServicesBlockStoreGateway*`)
- [x] 1.2 Document Block Store dependency in `docs/agents/TECH_STACK.md`
- [x] 1.3 Update `docs/design/drive-backup-key-model.md` for the opt-in (OFF by default) E2EE Block Store passphrase transfer toggle

## 2. Domain & Infrastructure Layer
- [x] 2.1 Add `TransferProtectionStatus`, `CloudRestoreState`, `CloudSecretTransferStore`, and restore/status observation use cases in `features/cloud/domain/`
- [x] 2.2 Implement `BlockStoreGateway`, `PlayServicesBlockStoreGateway`, and `BlockStoreCloudSecretTransferStore` in `infrastructure/cloud/` with strict E2EE gating and zero secret logging
- [x] 2.3 Bind `BlockStoreGateway` and `CloudSecretTransferStore` in `core/di/CloudAccountModule.kt`
- [x] 2.4 Update `CloudAccountRepository` and `CloudAccountRepositoryImpl` to mirror credentials on creation and refresh rotation, delete on clear (including `clearCloudAccount()` hook for #293), and implement the 2×2 restore-trap matrix with newer-local-token guard

## 3. Drive Backup Passphrase Transfer Opt-In
- [x] 3.1 Add `transferPassphraseInBlockStore: Boolean = false` to `DriveBackupSettings` and persist it in `SharedPrefsDriveBackupPreferences`
- [x] 3.2 Update `EnableDriveBackupUseCase`, `ChangeBackupPassphraseUseCase`, and `DisableDriveBackupUseCase` to respect opt-in transfer and delete on disable
- [x] 3.3 Add `SetDrivePassphraseTransferUseCase` (checks E2EE availability, saves on opt-in, deletes on toggle off)

## 4. Startup / Resume Wiring & UI
- [x] 4.1 Wire non-blocking `Dispatchers.IO` restore check in `TempoApp.onCreate()` and `MainActivity.onResume()` gated behind `FeatureFlag.CLOUD_ACCOUNT`
- [x] 4.2 Update `CloudAccountContract`, `CloudAccountViewModel`, `CloudAccountScreen`, `CloudAccountContent`, `CloudTransferCards`, and `SettingsScaffold` for protection status, non-blocking recovery notice, and `RestoredWithoutLocalData` banner with Drive restore shortcut
- [x] 4.3 Update `SettingsContract`, `SettingsViewModel`, `SettingsDriveBackupDelegate`, and `DriveBackupScreen` for the opt-in passphrase transfer toggle (OFF by default, gated behind `FeatureFlag.CLOUD_ACCOUNT`, disabled with explanation when E2EE unavailable)
- [x] 4.4 Add localized strings to both `app/src/main/res/values/strings.xml` and `app/src/main/res/values-es/strings.xml`
- [x] 4.5 Update debug previews in `src/debug/` for new Cloud Account and Drive Backup states

## 5. Verification
- [x] 5.1 Add unit tests for `BlockStoreCloudSecretTransferStore` (fake gateway, strict E2EE gating, unavailable Play Services, round-trip, delete, corrupted payload, buffer zeroing)
- [x] 5.2 Add unit tests for `CloudAccountRepositoryImpl` (refresh-token mirroring, clear deletion, all 4 restore-trap matrix states, newer-local-token guard, flag-disabled zero IPC/network, zero network when opted out)
- [x] 5.3 Add unit tests for opt-in Drive backup passphrase sync, toggle-off deletion, disable deletion, and E2EE-unavailable rejection
- [x] 5.4 Update/add unit tests for `CloudAccountViewModel` and `SettingsDriveBackupDelegate` / `SettingsViewModel`
- [x] 5.5 Run `./gradlew :app:ktlintFormat :app:ktlintCheck :app:detekt :app:lintDebug :app:testDebugUnitTest :app:koverVerifyDebug :app:validateDebugScreenshotTest`
- [x] 5.6 Physical device-to-device Block Store transfer smoke test (verified on physical Pixel 7 with screen lock: account `ab3641d3` / device `4a84a381` restored via Google Play Services Block Store Folsom E2EE across `bmgr backupnow com.google.android.gms` + `adb uninstall` + `adb install`, and did not resurrect after `DELETE /v1/account` + second uninstall/reinstall; Drive passphrase transfer retired in #641)
