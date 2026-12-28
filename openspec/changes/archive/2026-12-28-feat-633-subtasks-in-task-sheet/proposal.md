## Why

GitHub issue [#633](https://github.com/sherrerapiqueras/tempo/issues/633) asks to move subtask creation into `TaskBottomSheet` and remove the add-subtask icon button from task cards. Right now, creating a subtask depends on an extra trailing button (`ic_add_row_below`) on `TaskItem` that crowds card titles at narrow widths across Tasks and Focus, while `TaskBottomSheet` cannot show, create, reorder, or navigate into a task's subtasks at all. Centralizing subtask management inside `TaskBottomSheet` with a unified `SubtaskItem` design cleans up task cards, enables adding subtasks while creating a parent task, and keeps Tasks and Focus visually and behaviorally consistent.

## What Changes

- **Remove add-subtask button from task cards (`TaskItem`)**
  - Delete the `ic_add_row_below` action from `TaskItem` (`TaskCard.kt`) across Tasks and Focus Agenda, freeing 48dp of horizontal space for titles and metadata.
  - Clean up `onAddSubtask` / `showAddSubtaskAction` wiring in `TasksContent`, `FocusContent`, and `PlanTaskRow`, and remove Focus's obsolete `TaskEditorTarget.NewSubtask` / `UiEvent.AddSubtask` flow.
- **Add Subtasks section inside `TaskBottomSheet` (top-level tasks only; 1-level nesting)**
  - Placed after Attachments and before the footer.
  - With **0 subtasks**: renders a compact `EditorPropertyRow` with the subtask icon and a tonal `EditorAddButton` ("Add subtask"), matching empty Reminder and Attachments rows.
  - With **≥ 1 subtask**: renders a full-width Option B header (icon + "Subtasks" + `X/Y` completion badge + "+ Add" button) above connected-group `SubtaskItem` rows with long-press drag-to-reorder.
  - When the parent task is completed, existing subtasks remain visible, toggleable, and editable, while "+ Add" is disabled.
- **Horizontal slide navigation between parent task and subtask inside the same sheet**
  - Tapping a subtask row or "+ Add" slides horizontally within the same `TempoModalBottomSheet` / docked pane container (no second modal) to the subtask editor or creation form.
  - Navigating from a parent task shows a top `← [Parent title]` pill; tapping the pill or pressing system Back (after IME dismissal per `task-editor-keyboard-dismissal`) slides back to the parent.
  - Opening a subtask directly from `TaskCard`, Focus Agenda, or Focus `ImmersiveSessionView` still shows the `← [Parent title]` pill so the user can slide to the parent on tap, while system Back closes the sheet directly.
  - Swipe-down, scrim tap, and `Escape` always close the entire sheet (flushing autosave or running the unsaved-changes guard).
  - Deleting a subtask entered from the parent slides back to the parent without closing the sheet; deleting a directly opened subtask closes the sheet.
- **Support draft subtasks during new parent task creation**
  - Adding, editing, reordering, and deleting subtasks works while creating an unsaved parent task, keeping drafts (and their pending attachments) in memory until the parent is confirmed and persisted atomically. Cancelling the parent discards drafts and cleans up temporary attachment copies.
- **Hide Category on subtasks (always inherit parent category)**
  - Remove the Category row from subtask sheets (matching Section, Periodicity, and Subtasks).
  - Remove the silent-unlink behavior that converted a subtask into a top-level task when changing its category; changing a parent task's category cascades to its direct subtasks.
- **Unify `SubtaskItem` across `TaskBottomSheet`, `TaskCard`, and Focus `ImmersiveSessionView`**
  - Use connected-group corners (`CardGroupPosition`) for subtask lists on every surface.
  - Show an attachment indicator icon (`ic_attach_file`) in `SubtaskMetadataRow` when a subtask has attachments.
  - Replace the trailing edit pencil (`ic_edit`) with a chevron (`>`).
  - Show the drag handle (`ic_drag_handle`) only where reordering is enabled and there are at least 2 subtasks (hidden in Focus Agenda, `PlanTaskRow`, `ImmersiveSessionView`, and single-subtask lists).

### Non-goals

- Multi-level subtask nesting beyond 1 level (subtasks never contain their own subtasks).
- Inline quick-add text field inside the subtask list (creation always uses the slide-in subtask form).
- Promoting a subtask to a standalone top-level task (out of scope for #633; needs its own explicit action if ever desired).
- Showing or managing subtasks inside the Today home screen widget.
- Changing backend (`:backend`) API or schema (purely `:app` client work).

## Capabilities

### New Capabilities
- `task-subtasks-sheet`: Manages subtasks inside `TaskBottomSheet` (empty/populated states, in-sheet horizontal slide navigation, draft subtasks during new task creation, parent category inheritance, keyboard-first back/dismiss semantics, removal of `TaskItem`'s add-subtask button, and unified `SubtaskItem` metadata/affordances).

### Modified Capabilities
- `connected-groups`: Extends connected-group card geometry (`CardGroupPosition`) to subtask lists inside `TaskBottomSheet`, `TaskCard`, and Focus `ImmersiveSessionView`.
- `adaptive-window-classes`: Updates the Focus docked task editor trigger wording (removing the obsolete subtask-card button reference) and states that parent ↔ subtask horizontal slide transitions remain inside the same modal sheet or docked pane across all window width classes.

## Impact

- **Domain & Data (`:app`)**: `TaskRepository` / `TaskRepositoryImpl` / `TaskDao` (cascading parent `categoryId` updates to direct subtasks and atomic creation of a new parent with draft subtasks + attachment rows in a Room transaction; scheduler side effects stay outside the transaction). `UpdateTaskUseCase` / `CreateTaskUseCase` unchanged in core contract or minimally extended via use case helper.
- **Tasks Presentation**: `TasksContract`, `TasksViewModel`, `TasksViewModelTaskActions`, `TasksScreen`, `TasksContent`, `TaskBottomSheet*` (new `TaskBottomSheetSubtasksSection.kt`), `TaskCard.kt`, `TaskCardMetadata.kt`, `TaskEditorBackHandler.kt`.
- **Focus Presentation**: `FocusContract`, `FocusViewModel`, `FocusContent`, `FocusEditors`, `PlanTaskRow`, `ImmersiveSessionView`.
- **Resources & Previews**: New localized strings across `values/strings.xml` and every `values-<locale>/strings.xml`; new `src/debug/` previews; chevron drawable if not already present.
- **Tests**: Unit tests for use cases and `TasksViewModel` (drafts, slide navigation, back semantics, category cascade), Compose UI tests (360dp narrow width, slide flow, keyboard-first back), and updated screenshot-test reference images reviewed via diff report.
