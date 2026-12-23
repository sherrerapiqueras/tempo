## 1. Preferences & Debug Manifest Cleanup

- [x] 1.1 Extend `FeatureFlagOverrides` and `BuildFeatureFlags` with `overridesAllowed`, `isMenuUnlocked()`, `setMenuUnlocked()`, and `resetAll()`, enforcing release-build lock-out.
- [x] 1.2 Exclude `feature_flag_overrides.xml` in `backup_rules.xml` and `data_extraction_rules.xml`.
- [x] 1.3 Delete `FeatureFlagsActivity.kt` and `app/src/debug/res/values/strings.xml`; remove the activity block from `app/src/debug/AndroidManifest.xml` while preserving `android:networkSecurityConfig`.

## 2. Settings State, Delegate, and UI

- [x] 2.1 Add `FeatureFlagItemUiState`, `UiState` fields, `UiEvent` variants, and `UiEffect` variants to `SettingsContract.kt`.
- [x] 2.2 Implement `SettingsFeatureFlagsDelegate.kt` and wire it into `SettingsViewModel.kt`.
- [x] 2.3 Make app version clickable in `AboutSection` and add animated `FeatureFlagsSettingsSection` below it in `SettingsContent.kt`.
- [x] 2.4 Add `SettingsPage.FEATURE_FLAGS` (guarded by `isFeatureFlagsMenuVisible` with bounce-back), cancellable toast handling, and `RestartApp` handling in `SettingsScreen.kt`.
- [x] 2.5 Create `FeatureFlagsContent.kt` with grouped `SettingsSection` cards for flags, restart notice, and actions.
- [x] 2.6 Add `FeatureFlagsContentPreviews.kt` in `src/debug/` (light/dark, default and overridden states).

## 3. Localization & Documentation

- [x] 3.1 Add all new `<string>` and `<plurals>` entries to both `app/src/main/res/values/strings.xml` and `app/src/main/res/values-es/strings.xml`.
- [x] 3.2 Update `AGENTS.md` ("Feature flags" section) to document the 7-tap hidden Settings menu.

## 4. Tests & Verification

- [x] 4.1 Update `BuildFeatureFlagsTest.kt` for `overridesAllowed`, `isMenuUnlocked`/`setMenuUnlocked`, `resetAll`, and release-build invariants.
- [x] 4.2 Add `SettingsFeatureFlagsDelegateTest.kt` covering 7-tap unlock progression, already-unlocked tap, release-mode no-op, toggle, reset, reset-all, hide, and restart events; update existing `SettingsViewModel` test constructors.
- [x] 4.3 Run `ktlintFormat`, `ktlintCheck`, `:app:detekt`, `:app:lintDebug`, `:app:testDebugUnitTest`, `:app:koverVerifyDebug`, and `:app:validateDebugScreenshotTest`.
- [x] 4.4 Validate OpenSpec change strictly (`openspec validate feat-hidden-feature-flags-settings-menu --strict`).
