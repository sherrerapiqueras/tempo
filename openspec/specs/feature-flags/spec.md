# feature-flags Specification

## Purpose
TBD - created by archiving change chore-feature-flag-registry. Update Purpose after archive.

## Requirements

### Requirement: Flags are declared once, with values per build
Every feature flag SHALL be declared in the `FeatureFlag` registry with the issue that turns it on, and SHALL have a debug and a release value in the build's flag registry. Code SHALL read flags through `FeatureFlags`, not through build constants.

#### Scenario: A flag missing from one side
- **WHEN** a flag is added to `FeatureFlag` but not to the build registry
- **THEN** the app does not compile

### Requirement: Flags can be tried in their other state
A developer SHALL be able to override any flag for a single build with a Gradle property, and in a debug build at runtime from a hidden Feature flags page inside Settings unlocked by tapping the app version 7 times; runtime overrides SHALL apply from the next app start. A debug build SHALL NOT ship a separate launcher icon for feature flags. A release build SHALL ignore runtime overrides, SHALL keep the menu permanently locked and hidden, and SHALL treat version taps as a no-op.

#### Scenario: Unlocking the hidden menu in a debug build
- **WHEN** a developer taps the app version text in Settings in a debug build
- **THEN** taps 1 through 3 produce no feedback, taps 4 through 6 show a countdown message with 3, 2, and 1 steps remaining (replacing any previous toast), and tap 7 unlocks and persists the menu, reveals the Developer section below About, and shows an unlocked confirmation

#### Scenario: Tapping version when already unlocked
- **WHEN** a developer taps the app version text in Settings while the feature flags menu is already unlocked
- **THEN** Tempo shows an already-unlocked confirmation without hiding or resetting the menu

#### Scenario: Release behaviour in a debug build
- **WHEN** a developer turns `CLOUD_ACCOUNT` off on the Settings › Developer › Feature flags page and restarts Tempo
- **THEN** Settings › Backup omits the Tempo account entry

#### Scenario: Resetting overrides preserves menu unlock
- **WHEN** a developer resets a single override or taps Reset all overrides on the Feature flags page
- **THEN** the cleared flag overrides revert to their build values and the feature flags menu remains unlocked

#### Scenario: Hiding the menu
- **WHEN** a developer taps Hide feature flags menu on the Feature flags page
- **THEN** the unlocked flag is persisted as false, the Developer section hides, and Settings returns to the main page

#### Scenario: Release build with an override file present
- **WHEN** a release build finds a stored override or unlocked flag in preferences
- **THEN** every flag keeps the value the build was made with, the menu remains locked and hidden, and tapping the app version does nothing

### Requirement: Flags are retired after launch
Once a flag is on in release builds for good, or the gated feature is retired, the flag and the code behind it SHALL be removed in the change that closes its activation or retirement issue.

#### Scenario: Drive backup goes live
- **WHEN** #565 turns `DRIVE_BACKUP` on in release
- **THEN** the same change may instead delete the flag, the hidden-entry branches in Settings and onboarding, and its registry entries

#### Scenario: Retired feature flag is removed
- **WHEN** a gated feature such as `DRIVE_BACKUP` is retired (#637)
- **THEN** the same change deletes the flag, the gated branches in Settings and onboarding, and its registry entries
