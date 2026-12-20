# Design

## Context

See `proposal.md` for motivation and scope.

In Tempo, the task editor is implemented as `TaskBottomSheet` / `TaskBottomSheetContent` (in `features/tasks/presentation/components/`) and hosted through the shared `TaskEditor` composable in `TasksScreen`, `FocusScreen`, and `FocusSessionScreen`. Both `TasksScreen` and `FocusScreen` collect one-time `TasksContract.UiEffect` events via `showTasksEffect` (`features/tasks/presentation/TasksEffects.kt`).

Key existing patterns and constraints:
- **Edit mode autosave:** When `task != null`, `TaskBottomSheetContent` uses `rememberEditorAutosaveController` + `DebouncedSnapshotEffect` (`EDITOR_AUTO_SAVE_DEBOUNCE_MS`), and `onSheetDismissRequest` flushes pending edits synchronously via `autosaveController.trySave(...)`.
- **Subtasks:** Stored as `Task` rows with `parentTaskId = parent.id`, ordered by `compareBy<Task> { it.sortOrder }.thenBy { it.id }`. Note that `TasksContract.UiState.subtasksMap` only indexes tasks in `selectedCategoryId`, whereas `uiState.tasks` contains all tasks across categories.
- **Iconography:** Editor icons (`ic_delete_forever`, `ic_flag`, `ic_category`, `ic_reminder`, `ic_repeat`, `ic_short_text`) use Material Symbols Rounded (`FILL=1`, weight 400, `960x960` viewport) with `android:tint="?android:attr/colorControlNormal"`.
- **Adaptive layouts & screenshot tests:** `TaskBottomSheet` adapts between a modal bottom sheet and a tablet `DockedEditorPane`. `AdaptiveSheetScreenshots` pins `DockedTasksScreenEditTask` as a blocking JVM screenshot test.
- **Layer rules:** `features/tasks/domain` must remain pure Kotlin (no `android.*`, Compose, or Room types).

## Goals / Non-Goals

**Goals:**
- Keep plain-text task formatting pure, deterministic, and thoroughly unit-tested in `features/tasks/domain/util/`.
- Wire Share through `TaskEditor`, `TasksContract`, `TasksViewModel`, and `showTasksEffect` so Tasks, Focus, and Focus Session editors all get sharing automatically without duplicating intent-launching code.
- Ensure live edits are both flushed to autosave and reflected immediately in the shared text.
- Match the existing Material Symbols Rounded filled icon language and adaptive sheet layout.

**Non-Goals:**
- Introducing new Room columns, preferences, or DI bindings.
- Changing `EditorBottomSheetFooter` or `HabitBottomSheet`.
- Supporting `ACTION_SEND_MULTIPLE` or `FileProvider` attachment sharing.

## Decisions

### 1. Pure-Kotlin formatter in `features/tasks/domain/util/TaskShareTextFormatter.kt`
Place the formatting logic in a stateless Kotlin object/function `TaskShareTextFormatter.format(title: String, description: String, subtasks: List<Task>): String` (and a small data class `TaskSharePayload(val subject: String, val text: String)` or direct `subject` + `text`).

- **Formatting rules:**
  - Trim `title` (also used as `EXTRA_SUBJECT`).
  - Trim `description`; include only if non-blank.
  - Filter `subtasks` to those with non-blank trimmed titles, preserving caller order (already sorted by `sortOrder`, then `id`), formatted as `"- [x] $trimmedTitle"` when `isCompleted` else `"- [ ] $trimmedTitle"`, joined by `"\n"`.
  - Join non-empty sections (`title`, optional `description`, optional `subtasks` block) with `"\n\n"`.
- **Why not a Hilt-injected UseCase on `TasksViewModel`?** `TasksViewModel` already has 22 constructor parameters and no repository/scheduler dependency is needed to format strings. A stateless utility under `features/tasks/domain/util/` mirrors `TaskReminderDateUtil` and `PlanReminderTimeUtil`, stays 100% pure Kotlin, and avoids constructor bloat / detekt `LongParameterList` churn.

### 2. Subtask resolution across all tasks in `TasksViewModel`
When handling `TasksContract.UiEvent.ShareTask(taskId, title, description)`:
- Look up subtasks from `_uiState.value.tasks.filter { it.parentTaskId == taskId }.sortedWith(compareBy<Task> { it.sortOrder }.thenBy { it.id })`.
- Guard against blank trimmed title (no-op if blank).
- Format via `TaskShareTextFormatter` and send `TasksContract.UiEffect.ShareTask(subject, text)` on `_uiEffect`.
- **Alternative considered:** Reading `uiState.subtasksMap[taskId]`. Rejected because `subtasksMap` filters by `selectedCategoryId`, which would drop subtasks if the task was opened from a reminder notification in another category or if the user changed the task's category inside the editor before tapping Share.
- **Alternative considered:** Querying `taskRepository` asynchronously in a coroutine. Unnecessary because `uiState.tasks` is already kept live in memory from `taskRepository.getAllTasks()`, making the share dispatch synchronous and instantaneous with no extra DB round-trip.

### 3. Autosave flush before sharing in `TaskBottomSheetContent`
Add an optional `onShare: ((title: String, description: String) -> Unit)? = null` callback to `TaskBottomSheet` / `TaskBottomSheetContent`.
- Inside `TaskBottomSheetContent`, wrap `onShare` so tapping the Share button:
  1. Checks `taskTitle.isNotBlank()`.
  2. If `autoSaveEnabled`, builds the current `TaskFormSnapshot` and calls `autosaveController.trySave(...)` (the exact same helper used by `onSheetDismissRequest`) to flush pending debounced edits immediately.
  3. Invokes `onShare(taskTitle, descriptionState.value.text)` without calling `onDismiss()`.
- **Why flush on tap?** Prevents the user from sharing updated text and then losing that edit if the OS kills the process while they switch into another app from the share sheet, and ensures the saved task matches what was shared.

### 4. Trailing `IconButton` in `TaskTitleSection`
In `TaskTitleSection` (`TaskBottomSheetFormSections.kt`):
- Render an `IconButton` at the trailing end of the title `Row` when `task != null && actions.onShare != null`.
- Align `TaskTitleSection` so that multi-line titles (up to 5 lines per `editor-title-input`) keep the trailing share icon visually balanced with the leading checkbox (`Alignment.CenterVertically` matches the existing `Row`, or align with the first line — verify visually in `DockedTasksScreenEditTask` screenshot diff).
- Icon: `R.drawable.ic_share` — Material Symbols Rounded, filled (`FILL=1`, weight 400, `960x960`), tinted `MaterialTheme.colorScheme.onSurfaceVariant` when enabled (and default disabled alpha when `taskTitle.isBlank()`).
- Content description: `stringResource(R.string.share_task)` (`"Share task"` / `"Compartir tarea"`).
- Add a test tag constant `TASK_BOTTOM_SHEET_SHARE_BUTTON_TEST_TAG` in `TaskBottomSheetModels.kt` for UI testing.

### 5. Android Share Intent dispatch in `TasksEffects.kt`
Extend `TasksContract.UiEffect` with:
```kotlin
data class ShareTask(
    val subject: String,
    val text: String,
) : UiEffect
```
Handle it in `showTasksEffect`:
- Build `Intent(Intent.ACTION_SEND)` with `type = "text/plain"`, `putExtra(Intent.EXTRA_SUBJECT, effect.subject)`, `putExtra(Intent.EXTRA_TEXT, effect.text)`.
- Wrap with `Intent.createChooser(sendIntent, context.getString(R.string.share_task))`.
- Launch via `context.startActivity(chooser)` inside a `try { ... } catch (_: ActivityNotFoundException) {}` block (matching `openAttachment` in `TaskAttachmentsSection.kt`).
- Because `TasksScreen` and `FocusScreen` both route `viewModel.uiEffect` through `showTasksEffect`, no screen-specific duplication is needed.

### 6. Screenshot test coverage
Update `DockedTasksScreen` in `app/src/screenshotTest/.../AdaptiveSheetScreenshots.kt` to pass `onShare = if (task != null) ({ _, _ -> }) else null` so `DockedTasksScreenEditTask` accurately pins the real edit-mode title row with the Share button (while `DockedTasksScreenNewTask` confirms no Share button appears in create mode). Regenerate and visually inspect the screenshot diff report.

## Risks / Trade-offs

- **Multi-line title alignment with trailing Share icon** → When a task title wraps to 2–5 lines, a vertically centered trailing button could drift away from the first line if `EditorTitleField` grows tall; check `TaskTitleSection` alignment alongside `TaskCompletionCheckbox` and visually verify in the screenshot test diff.
- **Note apps duplicating title via `EXTRA_SUBJECT` + `EXTRA_TEXT`** → Explicitly accepted trade-off: setting `EXTRA_SUBJECT` gives email apps a proper subject line, while messaging apps ignore it.
- **Reminder/recurrence invariants** → Not touched by this change; flushing autosave reuses the existing `onAutoSave` / `CreateOrUpdateTask` pipeline and preserves all existing transaction and scheduler boundaries.
