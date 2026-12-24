# Design

## Context

See [proposal.md](proposal.md) for motivation.

`TempoBottomNavigation` already detects reselect taps (`currentRoute == item.route`) and invokes `onReselect(item.route)`. Currently `PersistentFloatingBar` forwards only `TasksRoute` to `tasksState.onReselect()`. `RoutinesFloatingBarState` does not yet have an `onReselect` callback.

In Routines, `RoutinesViewModelActions.kt` already defines an unused internal helper `selectToday()`, which computes today via `Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date` and updates `selectedDate`, `scheduledTimelineItems`, and `unscheduledTimelineItems`. `RoutinesViewModel` also tracks `lastSeenToday` (used by `onTabShownOn` to roll over the timeline at midnight only when the user has not picked a custom day).

## Goals / Non-Goals

**Goals:**
- Mirror the existing `TasksFloatingBarState.onReselect` wiring for Routines with minimal changes.
- Reuse the existing `selectToday()` helper in `RoutinesViewModelActions.kt` and keep `lastSeenToday` accurate when reselecting across midnight.
- Avoid redundant state updates when `selectedDate` is already `today`.

**Non-Goals:**
- Changing `onTabShownOn` behavior when navigating from another tab into Routines.
- Refactoring `TempoBottomNavigation` or introducing a generic reselect registry.
- Touching Focus tab reselect behavior.

## Decisions

1. **Mirror `TasksFloatingBarState.onReselect` in `RoutinesFloatingBarState`**
   - Add `val onReselect: () -> Unit = {}` to `RoutinesFloatingBarState`.
   - In `PersistentFloatingBar`, forward reselect with a `when (route)` expression:
     ```kotlin
     onReselect = { route ->
         when (route) {
             RoutinesRoute -> routinesState.onReselect()
             TasksRoute -> tasksState.onReselect()
             else -> Unit
         }
     },
     ```
   - Wire `RoutinesScreen` to pass `onReselect = { viewModel.onEvent(RoutinesContract.UiEvent.SelectToday) }` inside `SideEffect`.
   - *Alternative considered:* Using `RoutinesContract.UiEvent.SelectDate(today)` from `RoutinesScreen`. Rejected because computing `today` in the composable leaks clock logic into UI and misses keeping `lastSeenToday` in sync.

2. **Add `RoutinesContract.UiEvent.SelectToday` and harden `selectToday()`**
   - Add `data object SelectToday : UiEvent` under the navigation/date section of `RoutinesContract.UiEvent`.
   - In `RoutinesViewModel.onEvent`, dispatch `UiEvent.SelectToday -> selectToday()`.
   - Update `selectToday()` to accept a default `today: LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())` (or delegate to `selectTodayOn(today)` for deterministic unit testing, matching `onTabShownOn(today)`), update `lastSeenToday = today`, and return early without mutating state when `uiState.value.selectedDate == today`.
   - No database transactions or scheduler side effects are involved — this is purely presentation state.

## Risks / Trade-offs

- **Assumed interpretation of #629** → Issue #629 has only the title `feat: default to Today when tapping in Routines tab` with no body. This design interprets it as reselecting the already-open Routines tab (consistent with #452 / `tab-reselect` and preserving the existing #438 behavior where switching from another tab keeps a user-picked day). If the user intended resetting on every tab switch into Routines as well, `onTabShownOn` would need to change instead.
