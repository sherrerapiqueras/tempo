# Design

## Context

See `proposal.md` for motivation and scope. `FocusViewModelPlanSheet.openPlanSheet()` loads the initial undated rows via `GetUndatedTasksUseCase.invoke()` and then observes `GetUndatedTasksUseCase.pinnedTo(originalReminders.keys)` while the sheet remains open. `FocusContract.PlanSheetState.group()` iterates `rows` sequentially and partitions them into `planned` and `unplanned` without re-sorting, so the list order in `PlanTasksSheet` is strictly determined by `GetUndatedTasksUseCase.withCategories()`.

## Goals / Non-Goals

**Goals:**
- Order top-level rows returned by both `GetUndatedTasksUseCase.invoke()` and `GetUndatedTasksUseCase.pinnedTo()` by priority (`HIGH` → `MEDIUM` → `LOW` → `null`), then `(rank, uid, id)`.
- Keep nested `subtasks` ordered by `(rank, uid, id)`.
- Reuse `Priority.sortOrder` with `nullsLast()` so priority ranking stays aligned with `TaskSortCriteria` without importing presentation-layer classes into the domain layer.

**Non-Goals:**
- Adding a configurable sort preference or UI control to `PlanTasksSheet`.
- Changing `FocusContract.PlanSheetState.group()`, `PlanTasksSheet`, or `GetFocusAgendaUseCase`.
- Introducing Room queries, schema changes, or migrations.

## Decisions

### 1. Sort inside `GetUndatedTasksUseCase.withCategories()`
- **Choice:** Define two private comparators in `GetUndatedTasksUseCase`:
  - `UNDATED_TASK_COMPARATOR = compareBy<Task, Int?>(nullsLast()) { it.priority?.sortOrder }.thenBy { it.rank }.thenBy { it.uid }.thenBy { it.id }`
  - `SUBTASK_COMPARATOR = compareBy<Task>({ it.rank }, { it.uid }, { it.id })`
- **Rationale:** `GetUndatedTasksUseCase` is the single domain source backing both initial load (`invoke()`) and pinned live updates (`pinnedTo()`). Sorting here keeps `invoke()`, `pinnedTo()`, `planSheet.unplanned`, and `planSheet.planned` automatically consistent with zero duplication across layers, matching how `GetFocusAgendaUseCase` owns agenda ordering.
- **Alternative considered:** Sorting only inside `FocusContract.PlanSheetState.group()` for `unplanned`. Rejected because it would leave `GetUndatedTasksUseCase` inconsistent with what the sheet shows, would make `planned` and `unplanned` jump order when toggled, and would duplicate ordering logic in the presentation layer.

### 2. Invariants, Transactions, and Scheduler Boundaries
- **Pure in-memory ordering:** Sorting is a pure Kotlin computation over emitted domain models (`Task`, `Priority.sortOrder`). It is deterministic and idempotent for any given snapshot of tasks.
- **No persistence or reminder side effects:** No database writes, transactions, Room schema updates, recurrence mutations, or AlarmManager/WorkManager scheduler calls are involved. Planning and unplanning continue to go through `UpdateTaskUseCase` / `RestoreTaskRemindersUseCase` unchanged.

## Risks / Trade-offs

- **Live reorder during editing** → If a user opens the task editor from the planning sheet and changes a task's priority, `pinnedTo()` re-emits the updated list sorted by the new priority. This is desirable and matches the requirement; `LazyVerticalGrid` already uses `key = { rows[index].task.id }` with `animateItem()`, so row transitions stay stable.
- **Cross-category `rank` tie-breaking** → When two tasks share the same priority (or are both unprioritized), `rank` is compared lexicographically with `uid` and `id` as final tie-breakers. This matches the existing `GetUndatedTasksUseCase` behavior and guarantees a total, deterministic order.
