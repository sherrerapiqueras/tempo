# connected-groups Specification

## Purpose
Group related items as connected cards (Tasks, Settings), size settings rows like Android Settings, and label the selected navigation tab.

## Requirements

### Requirement: Task cards form connected groups
In the Tasks list, the cards under one header (or the whole list when it has no headers) SHALL form one connected run: the run's first and last cards keep their round outer corners, the joins between its cards are tight, and the cards stand a narrow seam apart. The first item in the list SHALL keep the list's top inset whatever it is.

#### Scenario: Tasks sorted by priority
- **WHEN** the list is grouped under priority headers
- **THEN** each priority's tasks form their own run, rounded at its two ends

### Requirement: Settings options form connected groups
Each settings section's options SHALL stand as one connected group of cards, rounded at the group's two ends and joined tightly in between, without dividers. An option that hides SHALL fold away with its seam, and the group SHALL re-round to its new ends. Rows SHALL be at least 72dp tall, like Android's own Settings.

#### Scenario: Turning repeat reminders off
- **WHEN** the user turns off repeating missed reminders
- **THEN** the time option folds away and the switch's card rounds at both ends

### Requirement: The selected tab shows its name
On the bottom navigation bar the selected tab SHALL be filled with the primary colour and widen to show its name beside the icon, easing between tabs as the selection moves; the others SHALL stay icons. Rails SHALL fill the selected item with the same colour.

#### Scenario: Switching tabs
- **WHEN** the user goes from Tasks to Routines
- **THEN** the Tasks pill shrinks back to an icon while the Routines one widens to show its name

### Requirement: Subtask rows form connected groups
Subtask rows inside the task editor sheet, expanded task cards, Focus task planning, and the Focus immersive session view SHALL form a single connected run: the first and last rows keep rounded outer corners, interior joins use tighter corners, and consecutive rows are separated by a narrow seam. A single subtask row keeps rounded corners on all sides.

#### Scenario: Multiple subtasks inside the task editor or task card
- **WHEN** a task has three subtasks displayed in the task editor sheet, an expanded task card, or the Focus immersive session view
- **THEN** the first and third rows have rounded outer corners, the middle row has tight top and bottom corners, and consecutive rows sit a narrow seam apart

#### Scenario: Single subtask row
- **WHEN** a task has exactly one subtask
- **THEN** that row keeps rounded corners on all four sides

### Requirement: Habit chain rows form connected groups
Habit rows on `HabitChainCard` and inside the habit chain editor sheet SHALL form a single connected run: the first and last rows keep rounded outer corners, interior joins use tighter corners, and consecutive rows are separated by a narrow seam. A single habit row keeps rounded corners on all sides.

#### Scenario: Multiple habits on HabitChainCard or chain sheet
- **WHEN** a habit chain with three habits is rendered on `HabitChainCard` or inside the chain editor sheet
- **THEN** the first and third rows have rounded outer corners, the middle row has tight top and bottom corners, and consecutive rows sit a narrow seam apart

#### Scenario: Single habit in a chain
- **WHEN** a habit chain has exactly one habit
- **THEN** that row keeps rounded corners on all four sides
