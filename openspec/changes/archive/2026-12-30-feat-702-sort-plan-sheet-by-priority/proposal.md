# Proposal

Originating issue: [#702 — feat: sort by priority the unplanned tasks in planning sheet](https://github.com/sherrerapiqueras/tempo/issues/702)

## Why

Focus's planning sheet (`PlanTasksSheet`) pulls open, undated top-level tasks across every category through `GetUndatedTasksUseCase`. Today those rows are ordered solely by `(rank, uid, id)`. Because `rank` is a per-category manual order, high-priority undated tasks can be buried beneath lower-priority or unprioritized tasks from other categories when planning the day.

## What Changes

- Sort top-level tasks returned by `GetUndatedTasksUseCase` (`invoke()` and `pinnedTo()`) by priority from highest to lowest (`HIGH` → `MEDIUM` → `LOW`), with unprioritized tasks (`null`) placed last.
- Break ties within the same priority (and among unprioritized tasks) deterministically by `(rank, uid, id)`, matching the existing tie-breaking convention in `TaskSortCriteria`.
- Keep priority-first ordering active for pinned rows while the planning sheet is open (including after planning, unplanning, or live priority edits from the task editor).
- Keep nested `subtasks` ordered by their manual order `(rank, uid, id)` regardless of subtask priority.

### Non-Goals

- Adding a sort selector or toggle to `PlanTasksSheet`.
- Changing subtask ordering inside `UndatedTask`.
- Changing Focus agenda ordering (`GetFocusAgendaUseCase`) or Tasks tab sorting.
- Changing UI copy, layout, database schema, or reminder scheduling behavior.

## Capabilities

### New Capabilities

<!-- None -->

### Modified Capabilities

- `task-only-focus`: Add requirement that the Focus planning sheet orders undated top-level tasks by priority (`HIGH` → `MEDIUM` → `LOW` → unset) with deterministic `(rank, uid, id)` tie-breaking, while preserving manual rank order for nested subtasks.

## Impact

- **Domain (`features/tasks/domain/usecase/`):** `GetUndatedTasksUseCase.kt` (`withCategories`).
- **Presentation (`features/focus/presentation/`):** `FocusContract.PlanSheetState` and `PlanTasksSheet` automatically reflect the updated order because `group()` partitions `rows` while preserving relative order.
- **Tests:** `GetUndatedTasksUseCaseTest.kt` and `FocusPlanSheetViewModelTest.kt` (unit tests). No schema, migration, localization, or dependency changes.
