# Tasks

## 1. Presentation & Reselect Wiring

- [x] 1.1 Add `RoutinesContract.UiEvent.SelectToday`, dispatch it in `RoutinesViewModel.onEvent`, and update `selectToday()` (with a `selectTodayOn(today)` helper) to select `today`, sync `lastSeenToday`, and no-op when already on `today`. Verify with `RoutinesViewModelTest` covering selecting today from another day, no-op when already on today, and updating `lastSeenToday` after midnight.
- [x] 1.2 Add `onReselect: () -> Unit = {}` to `RoutinesFloatingBarState`, forward `RoutinesRoute` reselects in `PersistentFloatingBar`, and wire `RoutinesScreen` to emit `RoutinesContract.UiEvent.SelectToday`. Verify the project compiles with `./gradlew assembleDebug` (and review the diff to confirm Focus remains a no-op).

## 2. Verification

- [x] 2.1 Run `./gradlew ktlintFormat`, `./gradlew ktlintCheck`, `./gradlew :app:detekt`, and `./gradlew testDebugUnitTest` and verify all pass.
- [x] 2.2 Run `openspec validate feat-629-routines-tab-reselect-today --strict` and verify it passes.

## Workflow follow-up

- Archive the change with `openspec-archive-change` in the same PR once implementation and verification are complete.
