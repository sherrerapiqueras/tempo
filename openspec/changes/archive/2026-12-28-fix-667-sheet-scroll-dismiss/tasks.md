# Tasks

## 1. Specification & Planning

- [x] 1.1 Create `proposal.md`, `specs/modal-sheet-dismissal/spec.md`, `design.md`, and `tasks.md` under `openspec/changes/fix-667-sheet-scroll-dismiss/` and verify with `openspec validate fix-667-sheet-scroll-dismiss`

## 2. Transforms & Synchronous State

- [x] 2.1 Update `TempoModalSheetTransforms.kt` with `dismissSign`, `DISMISS_THRESHOLD_FRACTION`, `MAX_DISMISS_THRESHOLD` (128dp), `FLING_VELOCITY_THRESHOLD` (400dp/s), `dismissThresholdPx`, and velocity/offset-aware `shouldDismiss`, and verify with updated `TempoModalSheetTransformsTest.kt`
- [x] 2.2 Refactor `TempoModalSheetState.kt` to remember state per direction using synchronous `offsetPx` / `sheetExtentPx` / `isOpening`, a single cancelable `animationJob`, `dispatchDragDelta`, `settle`, and frame-locked `openFraction()`

## 3. Nested Scroll & Drag Wiring

- [x] 3.1 Replace `Initial`-pass drag interception in `TempoModalSheetGestures.kt` with `TempoModalSheetNestedScrollConnection`, passive `trackActiveTouchPointer`, and `Main`-pass `tempoModalSheetDrag`, and verify with new `TempoModalSheetNestedScrollConnectionTest.kt`
- [x] 3.2 Wire `startEntranceAnimation`, `sheetExtentPx` measurement (keeping `isExpandedToStatusBar` tied to window height), `trackActiveTouchPointer`, `nestedScroll`, and `tempoModalSheetDrag` on both sheet container and drag handle in `TempoModalSheet.kt`

## 4. Verification & Testing

- [x] 4.1 Run `./gradlew ktlintFormat && ./gradlew :app:ktlintCheck :app:detekt :app:testDebugUnitTest :app:koverVerifyDebug :app:compileDebugAndroidTestKotlin` and confirm zero errors and no growth in `app/detekt-baseline.xml`
- [x] 4.2 Add `TempoModalSheetGestureTest.kt` covering scrollable handoff, fling-to-top blocking, handle drag while scrolled, non-scrollable body drag, dirty sheet guard, `SectionReorderSheet` handle priority, and `TempoModalTopSheet`, and run it plus `SortBottomSheetTest`, `TaskBottomSheetTest`, and `HabitBottomSheetTest` on the `Pixel_10` AVD
- [x] 4.3 Review `git diff` and `git status` for animation races, double-counted drag, status-bar expansion, and stray changes
- [x] 4.4 Manual device feel check on Pixel 7 (or AVD) across modal sheets before archiving

## Workflow follow-up

- Archive the change with `openspec-archive-change` once manual device feel validation passes and PR delivery is ready.
