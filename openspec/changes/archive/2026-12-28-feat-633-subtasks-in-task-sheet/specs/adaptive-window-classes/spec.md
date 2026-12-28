## MODIFIED Requirements

### Requirement: Focus docks its task editor like the other tabs
From Large up, a task editor opened on Focus from the agenda or "Add Task" SHALL dock beside the agenda, keeping it visible with the edited task selected. Parent-to-subtask navigation SHALL slide inside that same docked pane (or modal sheet below Large). Tasks opened from Plan tasks SHALL open as a sheet over it. Below Large, the Focus task editor SHALL remain a modal sheet.

#### Scenario: Open a task from the agenda on a tablet
- **WHEN** the window is 1280 dp wide and the user taps "Responder correos de clientes" in the Focus agenda
- **THEN** the task editor docks beside the agenda, the agenda stays visible without a scrim, and that task's card is shown as selected

#### Scenario: Open a subtask from a docked parent task on Focus
- **WHEN** a parent task is docked on Focus at 1280 dp wide and the user taps a subtask or "+ Add" inside the editor
- **THEN** the editor slides horizontally to the subtask inside the same docked pane without un-docking or fading the agenda

#### Scenario: Open another task while one is docked
- **WHEN** a task is docked on Focus and the user taps a different task in the agenda
- **THEN** the pane shows the newly tapped task, and its card becomes the selected one

#### Scenario: Add a task from Focus on a Large window
- **WHEN** the window is 1280 dp wide and the user taps "Add Task" on Focus
- **THEN** a blank task editor docks beside the agenda

#### Scenario: Open a task while planning
- **WHEN** the Plan tasks sheet is open and the user opens one of its tasks
- **THEN** the task editor opens as a sheet over the Plan tasks sheet, and closing it returns to planning

#### Scenario: Phone
- **WHEN** the window is Compact and the user opens a task from the Focus agenda
- **THEN** the task editor opens as a modal bottom sheet, and navigating into a subtask slides horizontally within that same bottom sheet
