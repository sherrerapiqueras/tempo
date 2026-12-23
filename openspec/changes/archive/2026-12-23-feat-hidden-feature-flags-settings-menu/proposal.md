## Why

The debug feature flags screen currently ships as a separate "Tempo flags" launcher icon (`FeatureFlagsActivity` in `src/debug/`). That clutters the app drawer on developer devices and looks disconnected from Tempo's Settings UI. Moving it into a hidden Developer section in Settings — unlocked by tapping the app version 7 times, like Android's Developer options — keeps it one tap away inside the app while keeping release builds completely locked and unchanged.

## What Changes

- **Extend `FeatureFlagOverrides` / `BuildFeatureFlags`**: add `overridesAllowed` (backed by `BuildConfig.DEBUG`), `isMenuUnlocked()`, `setMenuUnlocked(unlocked)`, and `resetAll()` (clears flag overrides while preserving the unlocked state). Enforce that release builds (`overridesAllowed == false`) ignore stored overrides, always report `isMenuUnlocked() == false`, and no-op on `setMenuUnlocked()`.
- **Remove the standalone "Tempo flags" launcher entry**: delete `app/src/debug/java/com/mandrecode/tempo/debug/FeatureFlagsActivity.kt`, delete `app/src/debug/res/values/strings.xml`, and remove the `<activity android:name=".debug.FeatureFlagsActivity" ...>` declaration from `app/src/debug/AndroidManifest.xml` while preserving `android:networkSecurityConfig="@xml/network_security_config"`.
- **Add hidden Settings entry and inner page (`SettingsContract`, `SettingsViewModel`, `SettingsFeatureFlagsDelegate`, `SettingsScreen`, `SettingsContent`, `FeatureFlagsContent`)**:
  - Make the app version text in `AboutSection` silently clickable, triggering `VersionTapped`.
  - Use a 7-tap unlock flow in debug builds (taps 1–3 silent, taps 4–6 countdown toast showing 3/2/1 steps remaining, tap 7 unlocks and persists, subsequent taps show already-unlocked toast). Taps are a complete no-op in release builds (`!overrides.overridesAllowed`).
  - Show an animated `Developer` section below `AboutSection` containing a `Feature flags` entry once unlocked.
  - Render `SettingsPage.FEATURE_FLAGS` inside `SettingsPageScaffold` with Tempo's grouped M3 Expressive `SettingsSection` cards: one row per `FeatureFlag` (name, description, build default + `#activationIssue`, overridden indicator + inline `Reset` button when overridden, Material 3 `Switch`), restart notice, and actions (`Restart Tempo`, `Reset all overrides`, `Hide feature flags menu`).
  - Handle countdown/unlocked/already-unlocked effects with a single cancellable/reusable `Toast` so rapid taps replace the previous message immediately.
- **Exclude `feature_flag_overrides.xml` from Auto Backup / device transfer** in `backup_rules.xml` and `data_extraction_rules.xml`.
- **Add English and Spanish strings** with strict translation parity in `values/strings.xml` and `values-es/strings.xml`.
- **Add `src/debug/` previews** for `FeatureFlagsContent` (light/dark, default and overridden states).
- **Update `AGENTS.md`** ("Feature flags" section) to document the 7-tap Settings menu instead of the removed launcher entry.
- **Add/update unit tests** for `BuildFeatureFlags` and `SettingsFeatureFlagsDelegate` / `SettingsViewModel`.

## Capabilities

### New Capabilities
- None.

### Modified Capabilities
- `feature-flags`: replaces the standalone debug launcher activity with a hidden Settings menu unlocked by tapping the app version 7 times in debug builds, while preserving release-build lock-out and build-time Gradle property overrides.

## Impact

- **Data / Preferences:** `BuildFeatureFlags.kt`, `FeatureFlagOverrides`, `backup_rules.xml`, `data_extraction_rules.xml`.
- **Presentation (`features/settings/presentation/`):** `SettingsContract.kt`, `SettingsViewModel.kt`, new `SettingsFeatureFlagsDelegate.kt`, `SettingsScreen.kt`, `SettingsContent.kt`, new `FeatureFlagsContent.kt`.
- **Debug source set (`src/debug/`):** remove `FeatureFlagsActivity.kt`, remove `app/src/debug/res/values/strings.xml`, trim `AndroidManifest.xml` (preserving `networkSecurityConfig`), add `FeatureFlagsContentPreviews.kt`.
- **Resources & Docs:** `app/src/main/res/values/strings.xml`, `app/src/main/res/values-es/strings.xml`, `AGENTS.md`.
- **Tests:** `BuildFeatureFlagsTest.kt`, `SettingsFeatureFlagsDelegateTest.kt`, existing `SettingsViewModelTest.kt` / `SettingsViewModelVacationModeTest.kt` constructor updates.
- **Backend / `:backend`:** untouched.
