# Tasks

## 1. Proposal & Fix

- [x] 1.1 Validate OpenSpec change artifacts with `openspec validate fix-streak-pill-layout-fit`
- [x] 1.2 Update `HabitHistoryView.kt` with dynamic `maxLabelWidth`, constrained widest-line measurement, centered multi-line pill alignment, and `10.dp`/`4.dp` padding

## 2. Previews & Tests

- [x] 2.1 Add Light/Dark recovering-streak previews (3-day short row and 21-day full row) in `HabitHistoryViewPreviews.kt`
- [x] 2.2 Add `rendersRecoveringLabelOnSingleLine_whenFewDotsLeaveRoomInBottomSheetRow` and `hugsWrappedRecoveringLabelWithoutOverflow_inFullHistoryRow` to `HabitHistoryViewTest.kt` and verify on `Pixel_10` AVD

## 3. Quality Gates & Device Verification

- [x] 3.1 Run `./gradlew ktlintFormat` and `./gradlew :app:ktlintCheck :benchmark:ktlintCheck :app:detekt :app:lintDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:koverVerifyDebug` and verify `app/detekt-baseline.xml` remains at 155 entries
- [x] 3.2 Build, install, and launch `app-debug.apk` on connected Pixel 7 for manual verification

## Workflow follow-up

- Sync delta spec into `openspec/specs/habit-history-layout-stability/spec.md`, archive change to `openspec/changes/archive/2026-12-30-fix-streak-pill-layout-fit/`, and verify `openspec validate --specs` passes.
- Commit, push `fix/streak-pill-layout-fit`, and open a stacked PR targeting `chore/698-migrate-rounded-material-icons`.
