# Design

## Context

See `proposal.md` for motivation and scope. `TempoModalSheet` is the single custom modal-sheet primitive backing all 9 sheets in the app:

| Sheet | Direction | Scrollable body | Competing gestures |
|---|---|---|---|
| `TaskBottomSheet` | `Bottom` (or docked ≥1200dp) | `EditorSheetLayout` (`verticalScroll`) + `EditorSlideContainer` | Horizontal `LazyRow`s, 5-line `BasicTextField`, long-press subtask reorder |
| `HabitBottomSheet` | `Bottom` (or docked ≥1200dp) | `EditorSheetLayout` (`verticalScroll`) + `EditorSlideContainer` | Horizontal `LazyRow`s, `BasicTextField`, long-press chain reorder |
| `PlanTasksSheet` | `Bottom` | Middle `LazyVerticalGrid` + fixed header/footer | Clickable rows/chips |
| `FocusSessionSheet` | `Bottom` (or docked) | `SessionBody` (`verticalScroll`) | Horizontal `RecentSessionsRow`, steppers |
| `IconCategoryModal` | `Bottom` | `Column` (`verticalScroll`) | Clickable `FlowRow` icons |
| `SortBottomSheet` | `Bottom` | None | Clickable rows (`selectable`) |
| `SessionFinishedSheet` | `Bottom` | None | Action buttons |
| `SectionReorderSheet` | `Bottom` | None | 48dp handle icon with `detectDragGestures` |
| `CategoryEditSheet` | `Top` | `Column` (`verticalScroll`) | `TextField`, pickers, toggles |

Previously, `TempoModalSheetGestures.kt` intercepted pointer events on `PointerEventPass.Initial`, which stole downward drags before inner scrollables could react. As a result, `TempoModalSheet` attached drag-to-dismiss only to the 48dp handle.

## Goals / Non-Goals

**Goals:**
- Route touch drags cooperatively between inner scrollables, child drag gestures, and the sheet container without changing callers.
- Support continuous slow-drag handoff (Option 1A) while strictly ignoring fling momentum (`SideEffect`) and mouse-wheel scrolling.
- Keep drag offset updates synchronous (zero per-frame coroutine launch lag) and keep backdrop blur frame-locked to `openFraction()`.
- Maintain compatibility with predictive back, `hasUnsavedChanges` discard dialog, IME padding synchronization, and RTL layout factor for `End` sheets.

**Non-Goals:**
- Multi-detent anchor states (sheets remain Open ↔ Dismissed).
- Replacing `TempoModalSheet` with Material 3 `ModalBottomSheet`.

## Decisions

### 1. Cooperative `NestedScrollConnection` + `Main`-pass `Modifier.draggable`
- Placed on the outer `LayoutBox` inside `TempoModalSheetColumn`:
  - `trackActiveTouchPointer(hasActiveTouchPointer)` (passive `Initial` pass that **never consumes**)
  - `nestedScroll(nestedScrollConnection)`
  - `tempoModalSheetDrag(state, layoutFactor)` (`Main`-pass `Modifier.draggable`)
- `TempoModalSheetDragHandle` also uses `tempoModalSheetDrag(state, layoutFactor)` as a child so dragging the handle consumes the drag in `Main` pass (preventing double-counting by the parent) and always drags the sheet directly even when inner content is scrolled down.
- **Why over `Initial`-pass pointer input**: `Initial` pass steals drags from inner scrollables and child drag handles (`SectionReorderSheet`). `Main`-pass `draggable` plus `NestedScrollConnection` gives children first refusal and cooperates cleanly with Compose's `onPreScroll -> child -> onPostScroll -> overscroll` order.

### 2. Option 1A continuous handoff & fling/wheel guards
- `onPreScroll`: when `source == UserInput`, not dismissing, and `isDraggedFromRest` (sheet is displaced from `0` and not opening), consume delta first to move the sheet toward `0` before the child scrolls.
- `onPostScroll`: when `source == UserInput`, not dismissing, and `hasActiveTouchPointer()` is true, consume leftover dismiss-direction delta to drag the sheet.
- `SideEffect` source is ignored in both `onPreScroll` and `onPostScroll`, so fast flings stop at the scroll edge with normal overscroll stretch.
- `onPreFling` / `onPostFling`: only settle when `!isDismissing() && isDraggedFromRest()`, preventing fling momentum reaching the boundary from triggering dismissal.
- Mouse-wheel guard: `hasActiveTouchPointer` checks `event.changes.any { it.pressed && it.type != PointerType.Mouse }`, so wheel scrolls (which emit `UserInput` without a pressed non-mouse pointer) never pull the sheet.

### 3. Synchronous `TempoModalSheetState` remembered per direction
- Replace per-frame `Animatable.snapTo` coroutine launches with `offsetPx: MutableFloatState`, `sheetExtentPx: MutableFloatState`, `isOpening: MutableState<Boolean>`, and a single cancelable `animationJob: Job?`.
- Remember `TempoModalSheetState` keyed on `direction` inside `rememberTempoModalSheetState`, updating dynamic callbacks/thresholds via `rememberUpdatedState` so `animationJob` persists across recompositions and `LaunchedEffect(state)` runs the entrance animation once.
- `isExpandedToStatusBar` continues to compare `size.height >= state.dismissAxisSizePx.roundToInt()` (window height), **not** `sheetExtentPx`.
- `openFraction()` reads `offsetPx.floatValue` divided by `effectiveAxisSizePx()`, keeping `BackdropBlurHost` frame-locked.

### 4. Signed-axis transforms, sheet-extent threshold & velocity dismissal
- `TempoModalSheetDirection.dismissSign`: `Top -> -1f`, `Bottom -> 1f`, `End -> 1f`.
- `dismissThresholdPx(sheetExtentPx, maxDismissThresholdPx) = minOf(sheetExtentPx * 0.3f, maxDismissThresholdPx)` with `MAX_DISMISS_THRESHOLD = 128.dp`.
- `shouldDismiss(offset, sheetExtentPx, velocityPxPerSec, maxDismissThresholdPx, flingVelocityThresholdPx)`:
  - If `signedOffset <= 0f`, return `false` (never dismiss from rest).
  - If `signedVelocity <= -flingVelocityThresholdPx`, return `false` (cancel flick restores).
  - If `signedVelocity >= flingVelocityThresholdPx`, return `true` (intentional dismiss flick).
  - Otherwise return `signedOffset > dismissThresholdPx(sheetExtentPx, maxDismissThresholdPx)`.
- Default parameter values preserve existing 2-argument callers in tests.

## Risks / Trade-offs

- **Velocity tracking inside a translating `Surface`** → Verify via `TempoModalSheetGestureTest` on `Pixel_10` AVD that quick downward swipes dismiss via velocity and quick upward reversals restore; if translation distorts velocity, move gesture modifiers above `.offset`.
- **Handle `draggable` vs top content taps** → Keep the handle box at its existing 48dp height above the 24dp spacer; `draggable` only claims after vertical touch slop so taps pass through; verify with existing `TaskBottomSheetTest` and `HabitBottomSheetTest`.
- **Animation races (drag mid-entrance, predictive back mid-drag, discard dialog)** → Cancel `animationJob` synchronously on drag start, predictive back progress, restore, and dismiss; `isOpening` clears on entrance completion, drag, or predictive back.
- **No persistence or scheduler impact** → Pure presentation-layer change; no data invariants, database transactions, or reminder schedulers are touched.
