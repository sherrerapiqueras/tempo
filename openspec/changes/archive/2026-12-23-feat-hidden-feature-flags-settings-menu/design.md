## Context

`BuildFeatureFlags` already provides debug-only runtime overrides backed by `feature_flag_overrides` `SharedPreferences`, injected as both `FeatureFlags` and `FeatureFlagOverrides`. The UI for editing them lived in `src/debug/.../FeatureFlagsActivity.kt`, which exposed a second launcher icon ("Tempo flags").

Settings already uses an in-overlay inner page model (`SettingsPage`: `MAIN`, `DRIVE_BACKUP`, `CLOUD_ACCOUNT`) hosted by `SettingsScaffold` inside `SettingsPageScaffold`, with feature delegates (`SettingsBackupDelegate`, `SettingsDriveBackupDelegate`) keeping `SettingsViewModel` concise under detekt's `TooManyFunctions` limit.

## Goals / Non-Goals

**Goals:**
- Replace the standalone launcher activity with an in-app hidden Settings menu matching Tempo's M3 Expressive grouped card style.
- Mirror Android's 7-tap Developer options unlock pattern on the app version text in `AboutSection`.
- Keep release builds strictly locked down: `overridesAllowed == false` guarantees stored overrides and menu unlock state are ignored and version taps do nothing.
- Keep `SettingsViewModel` thin by extracting `SettingsFeatureFlagsDelegate`.
- Ensure adaptive layout parity automatically via `SettingsPageScaffold`.

**Non-Goals:**
- No remote config or network-backed feature flags.
- No runtime hot-reloading of flags (overrides still apply on next app start via explicit restart action).
- No changes to `:backend`.
- No removal of Gradle property overrides (`-Ptempo.flag.<NAME>=true|false`).

## Decisions

1. **Extend `FeatureFlagOverrides` directly** (`overridesAllowed`, `isMenuUnlocked()`, `setMenuUnlocked(Boolean)`, `resetAll()`):
   - Avoids introducing a separate preferences interface for a single debug-only prefs file.
   - `KEY_MENU_UNLOCKED = "__menu_unlocked__"` is namespaced with underscores so it can never collide with an uppercase `FeatureFlag.name`.
   - `resetAll()` removes only `FeatureFlag.entries.map { it.name }` so resetting overrides never locks the menu.
   - In `BuildFeatureFlags`, `setMenuUnlocked` and `setOverride` guard on `if (!overridesAllowed) return`, and `isMenuUnlocked()` returns `overridesAllowed && prefs.getBoolean(KEY_MENU_UNLOCKED, false)`.

2. **Extract `SettingsFeatureFlagsDelegate`**:
   - Follows the `SettingsBackupDelegate` / `SettingsDriveBackupDelegate` pattern.
   - Owns the in-memory `tapCount` counter, initializes `featureFlags` and `isFeatureFlagsMenuVisible` in `SettingsContract.UiState`, and handles all 6 feature-flag events.
   - Keeps `SettingsViewModel` small and directly unit-testable without Android Context or Compose.

3. **Cancellable single `Toast` in `SettingsScreen`**:
   - Hold a single `remember { mutableStateOf<Toast?>(null) }` reference (or local var inside `LaunchedEffect`) so rapid version taps cancel the previous toast before displaying the new countdown/unlocked toast.
   - Placed at system toast position so it never obscures the clickable version text at the bottom of Settings.

4. **Adaptive Layout**:
   - `FeatureFlagsContent` is a single-column scrollable list rendered inside `SettingsPageScaffold`, which already applies `adaptiveScreenContentLayout`, rail clearance, and top-bar adaptation (collapsing `TwoRowsTopAppBar` on compact phones, fixed `TopAppBar` on medium/expanded windows with floating rail). Behavior is identical across compact, medium, and expanded widths; no fixed screen-size constants are introduced.

5. **Preserve `networkSecurityConfig` in `src/debug/AndroidManifest.xml`**:
   - Only remove the `<activity android:name=".debug.FeatureFlagsActivity" ...>` block; keep `<application android:networkSecurityConfig="@xml/network_security_config" />`.

6. **Localization**:
   - Because `FeatureFlagsContent` lives in `src/main/`, its strings belong in `app/src/main/res/values/strings.xml` and must have matching Spanish translations in `app/src/main/res/values-es/strings.xml` so `lintDebug` passes `MissingTranslation` / `ExtraTranslation`.

## Risks / Trade-offs

- **Toast cancellation timing on newer Android versions**: Calling `previous?.cancel()` before `Toast.makeText(...).show()` matches standard Android behavior and avoids queued countdown lag on rapid taps.
- **Kover coverage**: Moving logic out of `src/debug` (which was excluded in Kover) into `src/main` brings `SettingsFeatureFlagsDelegate` and `FeatureFlagsContent` under Kover. Dedicated unit tests for `BuildFeatureFlags` and `SettingsFeatureFlagsDelegate` ensure coverage stays well above 80% line / 70% branch.
- **Auto Backup / Device Transfer**: Excluding `feature_flag_overrides.xml` from `backup_rules.xml` and `data_extraction_rules.xml` prevents developer overrides from migrating across devices.
