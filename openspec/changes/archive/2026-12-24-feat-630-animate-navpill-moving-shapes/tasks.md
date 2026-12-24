# Tasks

## 1. Elastic Indicator Physics & Geometry

- [x] 1.1 Create `NavPillIndicator.kt` in `core/ui/navigation/` with pure helpers for elastic leading/trailing spring selection by travel direction, initial-placement snap rules, and bounds clamping (`[0f, containerExtent]` with `end >= start`), and verify with unit tests in `NavPillIndicatorTest.kt` (`./gradlew testDebugUnitTest`).
- [x] 1.2 Implement the stateful composable indicator layer (`NavPillIndicatorContainer`) supporting horizontal (`BottomBarPill`) and vertical (`CompactRailPill`, `ExpandedRailPill`) axes, asymmetric edge `Animatable` springs, press-state corner radius forwarding, and hide/show animation when no tab is selected (Settings on rail), and verify compilation with `./gradlew compileDebugKotlin`.

## 2. Integrate Moving Indicator into TempoBottomNavigation

- [x] 2.1 Wire `BottomBarPill` in `TempoBottomNavigation.kt` to use the shared elastic moving indicator behind the tab `Row`, removing per-tab `primary` fill fades while preserving expanding labels, press corner pull, `FocusSessionChip` slot rendering, haptics, and TalkBack semantics; verify with `./gradlew testDebugUnitTest` and `TempoBottomNavigationReselectTest`.
- [x] 2.2 Wire `CompactRailPill` and `ExpandedRailPill` in `TempoBottomNavigation.kt` to use the vertical elastic moving indicator, hiding cleanly when `SettingsRoute` is active and snapping cleanly on return; update `@Preview` coverage in `src/debug/` if needed and verify with `./gradlew assembleDebug`.

## 3. Emulator Verification & Quality Gates

- [x] 3.1 Install and run the updated debug build on the Pixel 10 emulator (`emulator-5554`), switch across Routines, Focus, and Tasks (and verify active `FocusSessionChip` and rail layout if applicable), and capture screenshots/frames confirming the elastic moving shape looks crisp and settles cleanly with no clipping or visual artifacts.
- [x] 3.2 Run `./gradlew ktlintFormat`, `./gradlew :app:ktlintCheck`, `./gradlew :app:detekt`, `./gradlew testDebugUnitTest`, `./gradlew validateDebugScreenshotTest`, and `openspec validate feat-630-animate-navpill-moving-shapes --strict`, and confirm all checks pass cleanly.

## Workflow follow-up

- Archive the change with `openspec-archive-change` once implementation and emulator verification are complete and approved.
