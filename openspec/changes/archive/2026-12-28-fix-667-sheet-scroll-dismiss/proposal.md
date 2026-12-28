# Proposal

## Why

GitHub issue [#667](https://github.com/sherrerapiqueras/tempo/issues/667): Tempo's shared `TempoModalSheet` currently limits drag-to-dismiss to the 48dp handle area because its `Initial`-pass gesture detector would otherwise intercept scrolls from sheet content. Users naturally try to drag on the sheet body (or continuously scroll past the top edge) to close modal sheets, so restricting dismissal to the handle makes sheets feel unresponsive.

## What Changes

- Enable cooperative nested scrolling and body drag-to-dismiss on `TempoModalSheet` across all sheet directions (`Bottom`, `Top`, and `End`) without requiring caller changes:
  - Inner scrollables (`verticalScroll`, `LazyVerticalGrid`, multiline `BasicTextField`) keep full scroll control when not at the dismissal boundary.
  - Continuous slow drag past the dismissal boundary (top edge for bottom sheets, bottom edge for top sheets) smoothly hands off into dragging the sheet (Option 1A).
  - Dragging back toward the open position while the sheet is displaced moves the sheet back to rest before inner content resumes scrolling.
  - Fast fling momentum (`SideEffect`) hitting a scroll boundary does not move or dismiss the sheet.
  - Dragging the 48dp handle still drags the sheet directly even when inner content is scrolled down.
  - Non-scrollable sheet areas (headers, footers, non-scrollable sheets) dismiss via body drag using `Main`-pass `Modifier.draggable`, while child drag gestures (such as `SectionReorderSheet` handles and long-press subtask/chain reorder) keep priority.
  - Mouse-wheel scrolls at a boundary do not drag or dismiss the sheet.
- Base the distance dismiss threshold on the sheet's measured extent (`min(30% of sheet extent, 128.dp)`) instead of the full window height, and support intentional fling-velocity dismissal (`400.dp/s`) while cancel flings toward open always restore.
- Switch sheet drag offset updates from per-frame `Animatable.snapTo` coroutine launches to synchronous snapshot state (`MutableFloatState`) with cancelable animations so nested-scroll handoff and backdrop blur stay frame-locked.

### Non-Goals

- Multi-detent (half-expanded) sheet states — sheets remain single-detent (Open ↔ Dismissed).
- Migrating from `TempoModalSheet` to Material 3 `ModalBottomSheet`.
- Visual or layout changes to any individual sheet caller.
- Adding drag-to-dismiss to `TempoDockedSheet` at large window widths (≥1200dp).

## Capabilities

### New Capabilities
- `modal-sheet-dismissal`: Cooperative nested-scroll and body drag-to-dismiss behavior for shared modal sheets (`Bottom`, `Top`, `End`), including measured-extent thresholds, fling-velocity dismissal, mouse-wheel guarding, guarded unsaved-changes dismissal, and adaptive window-class behavior.

### Modified Capabilities
<!-- None — `modal-sheet-dismissal` does not yet exist in `openspec/specs/`. -->

## Impact

- Shared sheet primitive under `app/src/main/java/com/mandrecode/tempo/core/ui/components/`:
  - `TempoModalSheet.kt`
  - `TempoModalSheetState.kt`
  - `TempoModalSheetGestures.kt`
  - `TempoModalSheetTransforms.kt`
- Applies automatically to all 9 modal sheet callers (`TaskBottomSheet`, `HabitBottomSheet`, `PlanTasksSheet`, `FocusSessionSheet`, `IconCategoryModal`, `SortBottomSheet`, `SessionFinishedSheet`, `SectionReorderSheet`, `CategoryEditSheet`).
- JVM unit tests under `app/src/test/java/com/mandrecode/tempo/core/ui/components/` and Compose UI instrumented tests under `app/src/androidTest/java/com/mandrecode/tempo/core/ui/components/`.
- No new dependencies, no domain/data/Room changes, no backend changes, and no string resource changes.
