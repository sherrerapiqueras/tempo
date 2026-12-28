# task-subtasks-sheet Specification

## Purpose

Centralizes subtask viewing, creation, editing, deletion, and reordering inside the task editor sheet across Tasks and Focus, removes the add-subtask button from task cards, and standardizes subtask row presentation across every surface where subtasks appear.

## Requirements

### Requirement: Subtasks section inside the task editor sheet
The task editor sheet SHALL display a subtasks section for top-level tasks only, placed after the collapsible metadata section and before the footer. Both empty and populated states SHALL use a flush-left text-only `"Subtasks"` header (no leading icon) with the tonal `"+ Add"` button on the right, showing the completion count badge only when at least one subtask exists. Subtasks themselves SHALL NOT display a subtasks section.

#### Scenario: Top-level task with no subtasks
- **WHEN** the user opens the task editor for a top-level task that has zero subtasks
- **THEN** the sheet shows the flush-left text-only `"Subtasks"` header (no leading icon and no count badge) with the tonal `"+ Add"` button on the right

#### Scenario: Top-level task with one or more subtasks
- **WHEN** the user opens the task editor for a top-level task that has at least one subtask
- **THEN** the sheet shows the same flush-left text-only `"Subtasks"` header (no leading icon) with the completion count badge (`completed/total`) beside the title and the tonal `"+ Add"` button on the right above the connected subtask rows

#### Scenario: Morphing from empty to populated
- **WHEN** the user adds the first subtask from the empty-state `"+ Add"` button and returns to the parent task
- **THEN** the `0/1` completion count badge and the new subtask row appear beneath the same flush-left header without shifting the header position

#### Scenario: Parent task is completed
- **WHEN** the user opens the task editor for a completed top-level task that has subtasks
- **THEN** existing subtasks remain visible, toggleable, and navigable, while the `"+ Add"` action is disabled

#### Scenario: Subtask editor hides nested subtasks
- **WHEN** the user opens the editor for a subtask
- **THEN** no subtasks section is displayed

#### Scenario: Reorder subtasks inside the task editor
- **WHEN** a top-level task has two or more subtasks and the user long-press drags a subtask row to another position inside the task editor
- **THEN** the subtasks reorder in place and persist their new order (or update the draft order for an unsaved parent)

### Requirement: Horizontal slide navigation between parent task and subtask
Tapping a subtask row or "+ Add" inside the task editor SHALL transition horizontally within the same sheet or docked pane to the subtask editor or creation form, without closing and reopening the container.

#### Scenario: Open existing subtask from parent
- **WHEN** the user taps a subtask row while editing an existing parent task
- **THEN** pending parent edits are flushed to autosave and the sheet slides horizontally to the subtask editor showing a top `← [Parent title]` pill

#### Scenario: Create new subtask from parent
- **WHEN** the user taps "+ Add" (or "Add subtask") inside the parent task editor
- **THEN** the sheet slides horizontally to an empty subtask creation form (title focused, Cancel and Add actions) showing the top `← [Parent title]` pill

#### Scenario: Return to parent via breadcrumb pill
- **WHEN** the user taps the top `← [Parent title]` pill from a subtask view
- **THEN** any valid subtask edits are flushed (or unsaved new subtask confirmation is honored) and the sheet slides horizontally back to the parent task

#### Scenario: Delete subtask entered from parent
- **WHEN** the user deletes a subtask that was entered from the parent task editor and confirms deletion
- **THEN** the subtask is deleted (or removed from drafts) and the sheet slides back to the parent task without closing

#### Scenario: Delete subtask opened directly
- **WHEN** the user deletes a subtask that was opened directly from a task card or Focus and confirms deletion
- **THEN** the subtask is deleted and the sheet closes

### Requirement: Direct subtask entry provides parent context without changing Back exit
When a subtask is opened directly from a task card, the Focus agenda, or the Focus session view, the task editor SHALL display the top `← [Parent title]` pill so the user can slide to the parent on tap, while system Back closes the sheet directly.

#### Scenario: Tap parent pill on directly opened subtask
- **WHEN** the user opens a subtask directly from a task card and taps the `← [Parent title]` pill
- **THEN** the sheet slides horizontally to the parent task editor

#### Scenario: Press system Back on directly opened subtask
- **WHEN** the user opens a subtask directly from a task card or Focus and presses system Back with no text field focused
- **THEN** the sheet closes directly without sliding to the parent task first

### Requirement: Keyboard-first back routing and full-sheet dismissal
Back and dismissal gestures inside the task editor SHALL prioritize closing an active keyboard first, then returning to the parent task only when navigated from the parent, while swipe-down, scrim tap, and Escape always dismiss the entire sheet.

#### Scenario: Back closes keyboard before returning to parent
- **WHEN** the user is inside a subtask view entered from the parent with the keyboard open and a field focused, and invokes Back
- **THEN** focus is cleared and the keyboard closes without sliding back to the parent

#### Scenario: Second Back returns to parent
- **WHEN** the user invokes Back again while inside a subtask view entered from the parent and no field owns focus
- **THEN** the sheet slides back to the parent task instead of closing the sheet

#### Scenario: Scrim tap, swipe down, or Escape closes entire sheet
- **WHEN** the user taps the scrim, swipes the sheet down, or presses Escape while inside any subtask view
- **THEN** the entire sheet closes after flushing autosave or confirming unsaved changes

### Requirement: Draft subtasks during new parent task creation
The task editor SHALL allow adding, editing, toggling, reordering, and removing subtasks while creating a new unsaved parent task, keeping those subtasks as in-memory drafts until the parent task is saved.

#### Scenario: Save new parent with draft subtasks
- **WHEN** the user creates a new parent task, adds draft subtasks (including descriptions, priorities, reminders, or pending attachments), and confirms "Add task"
- **THEN** the parent task, its subtasks, and their attachments are saved together and any configured reminders are scheduled

#### Scenario: Cancel new parent with draft subtasks
- **WHEN** the user cancels or discards a new parent task that has draft subtasks with pending attachments
- **THEN** no parent or subtask rows are created and any temporary attachment files picked for the drafts are cleaned up

### Requirement: Subtasks inherit their parent's category
The subtask editor SHALL hide the category row (alongside section, periodicity, and subtasks) and SHALL NOT silently unlink a subtask into a top-level task. Changing a parent task's category SHALL move its direct subtasks to the same category.

#### Scenario: Subtask editor hides category
- **WHEN** the user creates or edits any subtask inside the task editor
- **THEN** the category row is not shown

#### Scenario: Changing parent category cascades to subtasks
- **WHEN** the user changes a parent task's category from Work to Personal
- **THEN** the parent task and all of its direct subtasks belong to Personal

### Requirement: Task cards omit the add-subtask button
Task cards across Tasks, Focus Agenda, and Focus task planning SHALL NOT display the trailing add-subtask icon button. Subtasks are added exclusively from inside the task editor sheet.

#### Scenario: Task card header actions
- **WHEN** a top-level task card is rendered in Tasks or Focus Agenda
- **THEN** no add-subtask icon button appears in the card's trailing actions (only the expand/collapse chevron when subtasks or overflowing description are present)

### Requirement: Unified subtask rows across surfaces
Subtask rows displayed in the task editor sheet, expanded task cards, Focus task planning, and the Focus immersive session view SHALL share the same visual design: attachment metadata icon when files are attached, a trailing chevron (`>`) instead of an edit pencil, and a drag handle shown only when reordering is enabled and at least two subtasks exist.

#### Scenario: Subtask with attachments shows attachment indicator
- **WHEN** a subtask has one or more attached files
- **THEN** its metadata row displays the attachment icon alongside any description, priority, reminder, or completion indicators

#### Scenario: Drag handle hidden when not reorderable or single item
- **WHEN** a subtask list is rendered in Focus immersive session view, Focus Agenda, Plan tasks, or contains only a single subtask
- **THEN** no drag handle icon is shown on the subtask rows

#### Scenario: Trailing chevron replaces edit pencil
- **WHEN** any subtask row is rendered in the task editor, task card, or Focus immersive session view
- **THEN** the trailing affordance is a chevron icon rather than an edit pencil icon
