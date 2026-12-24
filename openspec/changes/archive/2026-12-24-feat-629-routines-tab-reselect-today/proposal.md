# Proposal

## Why

Originating issue: [#629](https://github.com/mandrecode/tempo/issues/629).

Tapping the already-open Tasks tab resets it to the default category (#452), but tapping the already-open Routines tab currently does nothing. When a user is browsing yesterday or an upcoming day in Routines, reselecting the Routines tab should return them to Today — matching the home-state reset behavior established on Tasks.

## What Changes

- Tapping the already-open Routines tab in the navigation bar or rail selects Today and updates the timeline to show today's routines.
- If Today is already selected, reselecting the Routines tab is a no-op.
- Tapping the already-open Focus tab continues to do nothing.
- Switching to Routines from another tab continues to preserve a day the user explicitly picked (with the existing overnight rollover handled by `onTabShownOn`).

### Non-goals

- No change to switching *into* Routines from Tasks or Focus (the user's picked day remains preserved unless midnight passed while on the previous "today").
- No change to Focus reselect behavior.
- No scroll-to-top or other reset of the Routines list beyond selecting Today.
- No change to the `DayFilterRow` window (yesterday through five days ahead).

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `tab-reselect`: reselecting the open Routines tab selects Today instead of doing nothing; only Focus remains a no-op.

## Impact

- Navigation / UI: `RoutinesFloatingBarState` (add `onReselect`), `PersistentFloatingBar` (forward `RoutinesRoute` reselect to `routinesState.onReselect()`), `RoutinesScreen` (wire `onReselect` to `UiEvent.SelectToday`).
- Presentation: `RoutinesContract.UiEvent.SelectToday`, `RoutinesViewModel.onEvent`, `RoutinesViewModelActions.selectToday()` (reuse existing internal helper, make it a no-op when already on `today`, and keep `lastSeenToday` in sync).
- Tests: `RoutinesViewModelTest` (reselect from another day, no-op when already on today, `lastSeenToday` update after midnight).
- No domain, data, persistence, or localization changes.
