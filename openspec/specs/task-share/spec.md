# task-share Specification

## Purpose

Lets users share an existing task from the task editor as clean plain text through the Android system share sheet, including its title, optional description, and optional subtask checklist.

## Requirements

### Requirement: The task editor offers a share action for existing tasks
When editing an existing task (including a completed task or a subtask), the task editor SHALL display a trailing Share icon button on the title row. The editor SHALL NOT display the Share button when creating a new task.

#### Scenario: Editing an active top-level task
- **WHEN** the user opens an existing active task in the task editor
- **THEN** a Share icon button is shown at the trailing end of the title row

#### Scenario: Editing a completed task or a subtask
- **WHEN** the user opens a completed task or an existing subtask in the task editor
- **THEN** the Share icon button is shown at the trailing end of the title row

#### Scenario: Creating a new task
- **WHEN** the user opens the task editor to create a new task
- **THEN** no Share icon button is shown

### Requirement: Sharing requires a non-blank title
The Share button SHALL be enabled whenever the current title contains non-whitespace characters, and SHALL be disabled while the title is blank.

#### Scenario: Clearing the title temporarily
- **WHEN** the user deletes all text from the title field while editing an existing task
- **THEN** the Share button becomes disabled and tapping it does not open the share sheet

#### Scenario: Restoring a non-blank title
- **WHEN** the user types non-whitespace text back into the title field
- **THEN** the Share button becomes enabled again

### Requirement: Shared text contains title, optional description, and optional subtasks
The shared plain text SHALL include the trimmed task title, followed by the trimmed description when non-blank, followed by any subtasks rendered as Markdown checklist lines (`- [ ] <title>` for incomplete, `- [x] <title>` for completed) using each subtask's trimmed title in display order. Non-empty sections SHALL be separated by a single blank line. Metadata fields (reminder, periodicity, priority, category, section, parent completion state) and file attachments SHALL NOT be included.

#### Scenario: Task with title only
- **WHEN** the user shares a task with title "Buy groceries", an empty or whitespace-only description, and no subtasks
- **THEN** the shared text is `Buy groceries` with no trailing blank lines

#### Scenario: Task with title and description
- **WHEN** the user shares a task with title "Buy groceries" and description "Get organic if available" and no subtasks
- **THEN** the shared text is `Buy groceries`, a blank line, and `Get organic if available`

#### Scenario: Task with title, description, and subtasks
- **WHEN** the user shares a task with title "Buy groceries", description "Get organic if available", incomplete subtask "Milk", and completed subtask "Eggs"
- **THEN** the shared text is `Buy groceries`, a blank line, `Get organic if available`, a blank line, `- [ ] Milk`, and `- [x] Eggs`

#### Scenario: Task with subtasks and no description
- **WHEN** the user shares a task with title "Buy groceries", a blank description, and subtasks "Milk" (incomplete) and "Eggs" (completed)
- **THEN** the shared text is `Buy groceries`, a blank line, `- [ ] Milk`, and `- [x] Eggs`

#### Scenario: Task with metadata and file attachments
- **WHEN** the user shares a task that has a reminder, periodicity, priority, category, section, and attached files
- **THEN** the shared text contains only the title, optional description, and optional subtasks, and no files are attached to the share intent

#### Scenario: Subtasks are resolved regardless of active category filter
- **WHEN** the user opens a task with subtasks from another category (for example, via a notification or after changing its category in the editor) and taps Share
- **THEN** the task's subtasks are still included in the shared text in display order

### Requirement: Sharing uses live edits and keeps the editor open
Tapping Share SHALL flush any pending autosave edits for the task, format the live edited title and description currently shown in the editor, open the Android system share sheet with `text/plain` content (`EXTRA_TEXT` set to the formatted text and `EXTRA_SUBJECT` set to the trimmed title), and keep the task editor open. If no share handler can be launched on the device, the app SHALL fail gracefully without crashing.

#### Scenario: Sharing immediately after editing
- **WHEN** the user edits the title or description of an existing task and taps Share before the autosave debounce finishes
- **THEN** the edit is saved, the Android share sheet opens with the updated title and description in the shared text and subject, and the task editor remains open

#### Scenario: Returning from the share sheet
- **WHEN** the user completes or cancels the Android share sheet
- **THEN** the task editor is still open on the same task

#### Scenario: No share target available on device
- **WHEN** the user taps Share on a device where starting the system share chooser fails
- **THEN** the app does not crash and the task editor remains usable
