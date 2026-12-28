# Design

## Context

See `proposal.md` for motivation and scope (GitHub issue [#633](https://github.com/sherrerapiqueras/tempo/issues/633)).

Key facts observed in the current codebase:
- `TaskBottomSheet` (`features/tasks/presentation/components/TaskBottomSheet*.kt`) is shared by both Tasks (`TasksScreen.kt`) and Focus (`FocusEditors.kt` → `FocusTaskEditor`, which hosts its own `TasksViewModel` instance).
- `TaskItem` (`TaskCard.kt`) currently renders `ic_add_row_below` in its trailing actions row; `PlanTaskRow` passes `showAddSubtaskAction = false`, while `FocusContent` wires `FocusContract.UiEvent.AddSubtask` → `FocusContract.TaskEditorTarget.NewSubtask`.
- `SubtaskItem` (`TaskCardMetadata.kt`) is reused directly by `TaskItem` (Tasks, Focus Agenda, `PlanTaskRow`) and `ImmersiveSessionView` (Focus active session). Today it renders loose 20dp pills, shows `ic_drag_handle` unconditionally even where drag-to-reorder is not wired, omits an attachment icon in `SubtaskMetadataRow`, and uses `ic_edit` as the trailing icon.
- `TaskBottomSheet` already uses a focus-priority `PredictiveBackHandler` (`TaskEditorBackHandler.kt`) per `task-editor-keyboard-dismissal` so Back closes the IME before dismissing the sheet.
- `TaskAttachmentsSection` demonstrates the project's pattern for pending items during new task creation (files copied before parent insert, persisted on confirm, cleaned up on cancel / next startup).
- `TaskDao` already stores `parentTaskId` (1-level nesting enforced by `CreateTaskUseCase.topLevelAncestorOf`) and `sortOrder`.

## Goals / Non-Goals

**Goals:**
- Single-sheet parent ↔ subtask navigation using an internal horizontal slide animation that works identically inside Modal Bottom Sheet, Modal Side Sheet, and Docked Supporting Pane.
- Draft subtasks during new parent task creation without premature DB writes.
- Unified `SubtaskItem` across `TaskBottomSheet`, `TaskCard`, and Focus `ImmersiveSessionView`.
- Clean removal of `ic_add_row_below` and Focus `NewSubtask` / `AddSubtask` plumbing.
- Atomic persistence for parent+subtasks creation and parent category cascading, keeping Android reminder scheduler calls outside DB transactions.

**Non-Goals:**
- Multi-level nesting beyond 1 level.
- Inline quick-add input inside the subtask list.
- Promoting subtasks to standalone top-level tasks.
- Today home screen widget subtask support.
- Backend (`:backend`) changes.

## Decisions

### 1. Single-sheet horizontal slide state machine (`TasksContract.TaskFormState`)
Instead of stacking a second `ModalBottomSheet` or swapping Focus/Tasks destinations, represent the active editor pane inside `TasksContract.TaskFormState`:
- `activePane: TaskEditorPane` (`Parent` or `Subtask(enteredFromParent: Boolean, draftTempId: Long?)`) — or a nested `SubtaskEditorState` holding the subtask's own editable form snapshot while keeping the parent's `TaskFormState` intact in memory (title, description, category, section, priority, reminder, periodicity, attachments, and `draftSubtasks`).
- `draftSubtasks: ImmutableList<SubtaskDraft>` (used when `editingTask == null`, each with a monotonically increasing local `tempId` so drag-reorder, edit, completion toggle, and delete stay stable).
- Inside `TaskBottomSheetContent`, wrap the scrolling form + footer in `AnimatedContent(targetState = activePaneKey, ...)` using horizontal `slideInHorizontally` + `fadeIn` together with `slideOutHorizontally` + `fadeOut`, keeping `TempoModalBottomSheet` (and its docked pane host) mounted throughout.
- **Why over a nested modal sheet?** Avoids double-scrim flicker, broken Predictive Back transitions, and docked-pane ejection on Large+ windows; automatically works in `FocusTaskEditor` without duplicating navigation logic.
- **Alternative considered:** Separate Navigation 3 route for subtasks — rejected because it would break the docked supporting pane layout and duplicate the editor in Focus.

### 2. Back-handler priority stack (respecting `task-editor-keyboard-dismissal`)
Composed inside `TempoModalBottomSheet` content in outermost-to-innermost order:
1. **Outermost:** `TempoModalBottomSheet` dismiss handler (scrim tap, swipe down, `Escape`, or unhandled Back) → flushes autosave (when editing persisted tasks) or runs the unsaved-changes confirmation guard, then closes the **entire** sheet (and cleans up temp attachment files for cancelled new parents/drafts).
2. **Middle:** `SubtaskReturnBackHandler` — `PredictiveBackHandler(enabled = isInSubtask && enteredFromParent)` → flushes autosave for an existing subtask (or checks unsaved changes on a new subtask) and slides back to the parent pane. Disabled when a subtask was opened directly from `TaskCard` / Focus so system Back closes the sheet immediately.
3. **Innermost:** existing `TaskEditorBackHandler` → owns Back whenever title or description field is focused and the IME is visible; clears focus once without sliding or dismissing.

The top `← [Parent title]` pill always slides to the parent pane regardless of `enteredFromParent` (if the parent wasn't yet loaded for a directly opened subtask, load it lazily by `parentTaskId` when opening the subtask editor so both pill label and slide target are ready).

### 3. Data invariants, transaction boundaries & scheduler side effects
- **1-level nesting invariant:** Subtasks section renders only when `parentTaskId == null` (and `CreateTaskUseCase` continues enforcing `topLevelAncestorOf`).
- **Category inheritance invariant:** Subtask editor hides the Category row completely; the silent-unlink branch (`shouldUnlink`) in `TasksViewModelTaskActions.createOrUpdateTask` is removed.
- **Parent category cascade (single Room transaction):**
  - When updating a parent task whose `categoryId` changed, update the parent row and cascade `categoryId` to all direct children (`WHERE parentTaskId = :parentId`) inside one Room `@Transaction` (e.g., `TaskDao.updateCategoryForSubtasks` called inside `database.withTransaction` in `TaskRepositoryImpl`).
  - Category changes do **not** alter reminder dates or alarms, so no scheduler side effects are needed for the cascade itself.
- **Atomic create parent + draft subtasks (Room transaction separate from scheduler):**
  - When saving a brand-new parent task with `N` `SubtaskDraft`s, insert the parent task, link its pending attachments, insert all draft subtasks (inheriting the parent's resolved `categoryId` and assigned sequential `sortOrder = index`), and link each subtask's pending attachments inside a **single Room transaction** so a failure never leaves orphan subtasks or partial trees.
  - **Outside the transaction** (after commit), invoke `TaskReminderScheduler.schedule(...)` for the parent and each saved subtask that has a non-null `reminderDate` and is not completed. Scheduling is idempotent per `task.id`; cancelling a task or deleting a subtask calls `TaskReminderScheduler.cancel(...)` after the DB operation.
- **Idempotency & autosave:**
  - Before sliding from an edited parent into a subtask, flush the parent's debounced autosave (same pattern as `onShareClick` in `TaskBottomSheetContent.kt`).
  - Before sliding back from an edited subtask to its parent, flush the subtask's debounced autosave.
  - Deleting a subtask entered from the parent invokes `DeleteTaskUseCase` (deletes tree + cancels reminder outside transaction), keeps the parent editor open, surfaces the existing Undo snackbar, and slides back to the parent.
  - Cancelling a new parent task removes temporary attachment files copied for both the parent and any `draftSubtasks` (existing startup orphan cleanup remains as a safety net).

### 4. Unified `SubtaskItem` API (`TaskCardMetadata.kt`)
Extend `SubtaskItem` with:
- `groupPosition: CardGroupPosition = CardGroupPosition.SINGLE` — drives rounded outer corners / tight inner corners (reusing existing connected-group shape tokens from `core/ui/components/`).
- `reorderable: Boolean = false` — renders `ic_drag_handle` only when `true`. Callers pass `reorderable = subtasks.size > 1` where drag-to-reorder is wired (`TaskItem` in Tasks, `TaskBottomSheetSubtasksSection`), and `false` everywhere else (`ImmersiveSessionView`, `PlanTaskRow`, Focus `AgendaRow`).
- Update `SubtaskMetadataRow` to show `ic_attach_file` when `subtask.hasAttachments`.
- Replace trailing `ic_edit` with existing `R.drawable.ic_chevron_right`.
- Keep checkbox and row touch targets ≥ 48dp (or Compose-expanded minimum touch target) without clipping at `360dp`.

### 5. `TaskBottomSheetSubtasksSection.kt` & Focus cleanup
- New focused composable file `features/tasks/presentation/components/TaskBottomSheetSubtasksSection.kt`:
  - **Empty (0 subtasks):** `EditorPropertyRow` with subtasks icon + tonal `EditorAddButton` (disabled when parent is completed).
  - **Populated (≥ 1 subtask):** Option B header (`[icon] Subtareas` + `X/Y` badge + `+ Añadir` tonal pill, disabled when parent is completed) + connected-group `SubtaskItem` rows with long-press drag-to-reorder (reusing the drag pattern from `TaskCard.kt` / `HabitBottomSheetChainComponents.kt`).
- `TaskCard.kt`: remove `ic_add_row_below` IconButton, `onAddSubtask`, and `showAddSubtaskAction` parameters.
- Focus cleanup: remove `FocusContract.TaskEditorTarget.NewSubtask`, `FocusContract.UiEvent.AddSubtask`, and related branches in `FocusViewModel`, `FocusEditors`, `FocusContent`, and `PlanTaskRow`.
- `FocusTaskEditor`: `openedFor` key continues identifying the outer opened task; internal slides between parent and subtask stay inside `TasksViewModel.taskForm`. Observe live `subtasksMap[editingTask.id]` so toggles, edits, reorders, and deletions update immediately inside the sheet.

### 6. Adaptability across window size classes
No layout logic reads `LocalConfiguration`; existing `currentWindowAdaptiveInfo()` / `SheetPlacement` drives container placement:
- **Compact (<600dp):** Modal Bottom Sheet; Option B full-width rows preserve maximum horizontal space at 360dp narrow width (no 48dp left gutter when populated).
- **Medium (600–839dp) & Expanded (840–1199dp) / short height (<480dp):** Modal Bottom Sheet or Modal Side Sheet; horizontal slide occurs inside the sheet body.
- **Large (1200–1599dp) & Extra-large (≥1600dp):** Docked Supporting Pane in both Tasks and Focus; parent ↔ subtask slides happen inside the pane without un-docking. Hardware keyboard supports `Escape` (close entire sheet) and `Alt+Left` / breadcrumb button (slide back to parent when in subtask).

### 7. Localization
Add new string resources in both `app/src/main/res/values/strings.xml` and `app/src/main/res/values-es/strings.xml` (only locale folder present): section title (`subtasks`), short add button (`add_subtask_short` or reuse `add_subtask`), back-to-parent content description, open-subtask content description, new-subtask label, draft badge label, delete-subtask label, and verify zero `MissingTranslation` / `ExtraTranslation` lint errors.

## Risks / Trade-offs

- **Complex `TaskFormState` with two concurrent editable forms (parent + subtask)** → Mitigate by isolating parent and subtask snapshots cleanly (`SubtaskEditorState`) and keeping autosave controllers keyed per `editorSessionId` + pane/task id so debounced saves never cross-write between parent and subtask.
- **Parent updated externally while viewing subtask (e.g., completed or deleted)** → Keep `subtasks` and `parentTask` observed live from the repository; if the parent disappears, close back safely.
- **Touch targets and truncation at 360dp narrow width** → Test Option B header (`Subtareas` + `X/Y` + `+ Añadir`) and `SubtaskItem` rows with metadata badges in Compose UI tests constrained to `360.dp`.
- **Drag-to-reorder inside a `verticalScroll` parent sheet** → Reuse the proven `detectDragGesturesAfterLongPress` + `measuredItemHeight` pattern already working in `HabitBottomSheetChainComponents.kt` and `TaskCard.kt`.
- **Screenshot test diffs** → Removing `ic_add_row_below` from `TaskItem` and updating `SubtaskItem` (connected corners, attachment icon, chevron, conditional drag handle) will shift existing screenshot baselines; inspect `app/build/reports/screenshotTest/preview/debug/index.html` carefully before committing updated references.
- **Unfinished `TaskItem` reorder support in Focus** → `FocusAgenda` does not persist manual subtask order; explicitly pass `reorderable = false` so users never see a dead drag handle.
