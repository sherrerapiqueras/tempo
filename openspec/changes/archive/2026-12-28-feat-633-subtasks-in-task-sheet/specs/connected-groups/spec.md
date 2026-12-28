## ADDED Requirements

### Requirement: Subtask rows form connected groups
Subtask rows inside the task editor sheet, expanded task cards, Focus task planning, and the Focus immersive session view SHALL form a single connected run: the first and last rows keep rounded outer corners, interior joins use tighter corners, and consecutive rows are separated by a narrow seam. A single subtask row keeps rounded corners on all sides.

#### Scenario: Multiple subtasks inside the task editor or task card
- **WHEN** a task has three subtasks displayed in the task editor sheet, an expanded task card, or the Focus immersive session view
- **THEN** the first and third rows have rounded outer corners, the middle row has tight top and bottom corners, and consecutive rows sit a narrow seam apart

#### Scenario: Single subtask row
- **WHEN** a task has exactly one subtask
- **THEN** that row keeps rounded corners on all four sides
