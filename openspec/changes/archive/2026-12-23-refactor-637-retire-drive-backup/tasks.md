# Tasks

## 1. Extract shared helper & remove Drive backup code

- [x] Extract `HasLocalDataUseCase` from `DriveRestoreUseCases.kt` to `HasLocalDataUseCase.kt`
- [x] Delete `DriveBackupModule.kt`, Drive backup models/repositories/scheduler/use cases, `DriveRestoreDialogs.kt`, `DriveRestoreFlow.kt`, `DriveBackupScreen.kt`, `DriveBackupDialogs.kt`, `SettingsDriveBackupDelegate.kt`, and `infrastructure/backup/drive/*`
- [x] Remove Drive hooks from `MainActivity.kt`, `Navigation.kt`, `NavigationDestinations.kt`, `SettingsScreen.kt`, `SettingsScreenEffects.kt`, `SettingsContent.kt`, `BackupSection.kt`, `SettingsContract.kt`, `SettingsViewModel.kt`, and `Onboarding*`
- [x] Clean up `FeatureFlag.DRIVE_BACKUP` from `FeatureFlag.kt`, `BuildFeatureFlags.kt`, and `app/build.gradle.kts` (plus Kover Drive exclusions)
- [x] Remove Drive backup passphrase mirror and Drive restore banner action from `CloudSecretTransferStore`, `BlockStoreCloudSecretTransferStore`, `CloudSecretReconciler`, `CloudRestoreState`, and `CloudAccount*`
- [x] Remove `libs.play.services.auth` from `app/build.gradle.kts` and `gradle/libs.versions.toml`
- [x] Update `AndroidManifest.xml`, `backup_rules.xml`, and `data_extraction_rules.xml` comments (without touching DB/attachment rules)

## 2. Previews, tests, and strings

- [x] Delete Drive backup debug previews, unit tests, and instrumented tests
- [x] Move trimmed `FakeCloudSecretTransferStore` into `CloudAccountTestFakes.kt`
- [x] Update `FeatureFlagsContentPreviews.kt`, `CloudAccountContentPreviews.kt`, `BuildFeatureFlagsTest.kt`, `SettingsFeatureFlagsDelegateTest.kt`, `SettingsViewModelTest.kt`, `SettingsViewModelVacationModeTest.kt`, `OnboardingViewModelTest.kt`, `OnboardingContentTest.kt`, `CloudAccount*Test.kt`, and `BlockStoreCloudSecretTransferStoreTest.kt`
- [x] Remove Drive backup/restore strings from `values/strings.xml` and `values-es/strings.xml`; add `cloud_account_just_now` and update `cloud_account_delete_disclosure_local`

## 3. Documentation

- [x] Add retired notices to `docs/design/drive-backup-key-model.md`, `docs/design/google-drive-backup-scopes.md`, and `docs/implementation/google-drive-setup.md`
- [x] Update `docs/BACKUP_FORMAT.md`, `docs/design/sync-boundary.md`, `docs/design/privacy-and-data-protection.md`, `docs/design/privacy-policy-v2-draft.md`, `docs/PRIVACY_POLICY.md`, `docs/agents/TECH_STACK.md`, and `docs/README.md`

## 4. Verification & archive

- [x] Run `openspec validate refactor-637-retire-drive-backup`
- [x] Run `./gradlew :app:ktlintFormat :app:ktlintCheck :app:detekt :app:lintDebug :app:testDebugUnitTest :app:koverVerifyDebug :app:validateDebugScreenshotTest`
- [x] Verify `app/detekt-baseline.xml` has zero deleted-file entries and count ≤ 155
- [x] Self-review diff against `origin/main` and fix any findings
- [x] Update checklist and archive `refactor-637-retire-drive-backup` before opening PR
