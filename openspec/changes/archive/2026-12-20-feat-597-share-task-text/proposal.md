# Proposal

Originating issue: [#597 — feat: share task in text format](https://github.com/sherrerapiqueras/tempo/issues/597)

## Why

Users often need to send a task's details or checklist to another person or paste it into another app (messaging, notes, email), but Tempo currently has no way to share a task from its editor. Adding a one-tap share action lets users hand off a clean plain-text version of any task through the Android system share sheet.

## What Changes

- Add a trailing **Share** icon button (Material Symbols Rounded, filled `share`) to the title row of the task editor (`TaskBottomSheet`) when editing an existing task (including completed tasks and subtasks).
- Keep the button disabled while the task title is temporarily blank, and omit it in create mode.
- Format the task as minimal plain human-readable text (`text/plain`): trimmed title, optional trimmed description, and optional subtasks rendered as a Markdown checklist (`- [ ]` / `- [x]`, title only), with non-empty sections separated by a single blank line.
- When tapped, flush any pending autosave edits, format the live edited title and description together with the task's current subtasks, and open the Android system share sheet (`Intent.ACTION_SEND`, `text/plain`) with `EXTRA_TEXT` set to the formatted body and `EXTRA_SUBJECT` set to the trimmed title, keeping the task editor open.
- Because the Focus screens reuse `TaskEditor` and `showTasksEffect`, sharing works consistently from Tasks, Focus, and Focus Session editors.

**Non-goals**

- Structured JSON export or task import formats (keep machine-interchange separate from human sharing).
- Including metadata fields (reminder, periodicity, priority, category, section, parent completion status) in the shared text.
- Sharing binary file attachments alongside or instead of text.
- Sharing habits, habit chains, or bulk-sharing multiple tasks/categories.
- Additional entry points outside the task editor (such as card overflow menus or swipe actions).

## Capabilities

### New Capabilities

- `task-share`: formatting an existing task (title, optional description, and optional subtasks checklist) into plain text and sharing it from the task editor via the Android system share sheet.

### Modified Capabilities

<!-- None: existing task editor title input and adaptive sheet requirements remain unchanged. -->

## Impact

- **Domain:** new pure-Kotlin formatter/use case in `features/tasks/domain/` to render a task's live title, description, and ordered subtasks into plain text.
- **Presentation:** `TasksContract` (event + one-time `ShareTask` effect), `TasksViewModel` (resolving current subtasks across all tasks and emitting the share effect), `TasksEffects` (launching `Intent.createChooser` for `ACTION_SEND` safely), `TaskEditor` / `TaskBottomSheet` / `TaskBottomSheetFormSections` (trailing Share `IconButton` in `TaskTitleSection` and autosave flush on tap).
- **Resources:** new `ic_share.xml` vector drawable (Material Symbols Rounded filled) and localized strings in `values/strings.xml` and `values-es/strings.xml`.
- **Tests & screenshots:** unit tests for the domain formatter and `TasksViewModel`, UI tests for `TaskBottomSheet`, and review/update of `AdaptiveSheetScreenshots` (`DockedTasksScreenEditTask`).
