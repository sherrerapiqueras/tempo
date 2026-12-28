## MODIFIED Requirements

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
