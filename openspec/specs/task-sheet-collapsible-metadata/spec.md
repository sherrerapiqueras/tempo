# task-sheet-collapsible-metadata Specification

## Purpose

Groups top-level task metadata controls into a collapsible borderless soft tonal tray above subtasks so users can focus on subtasks while keeping key task properties readable at a glance and one tap away.

## Requirements

### Requirement: Collapsible metadata container for top-level tasks
The task editor sheet SHALL group top-level task metadata controls (`Category`, `Section`, `Priority`, `Reminder`, `Periodicity`, and `Attachments`) inside a collapsible borderless soft tonal tray (`V2-D`) above subtasks, applying to top-level create/edit only and not to the subtask editor pane.

#### Scenario: Soft tonal tray adapts to surface and theme
- **WHEN** the collapsible metadata tray is displayed
- **THEN** it uses `surfaceContainer` on Light modal sheets, `onSurface @ 4%` on Dark modal sheets and Light docked panes, and `surfaceContainerHigh` on Dark docked panes

#### Scenario: Expanded metadata container shows external "Organize" header above tonal tray
- **WHEN** a top-level task editor opens with metadata expanded
- **THEN** an external flush-left `"Organize"` header (text aligned at `4dp` with `"Subtasks"`, trailing `36dp` `surfaceContainerHighest` squircle toggle flush at `end = 0dp`, chevron rotated `180°`, and a symmetric `6dp` concentric ripple halo extending horizontally around the row) appears above the `22dp`-radius borderless soft tonal tray containing the metadata controls

#### Scenario: Collapsed metadata tray is text-free and compact
- **WHEN** the metadata container is collapsed
- **THEN** the external `"Organize"` header is hidden and the `26dp`-radius soft tonal tray displays a single text-free clickable row (`minHeight = 52dp`) containing the semantic squircle summary and a trailing `36dp` `primaryContainer` circular toggle button

#### Scenario: Entire row and header toggle collapse state with coordinated animation
- **WHEN** the user taps anywhere on the collapsed summary row, anywhere on the expanded `"Organize"` header line, or presses Enter/Space while either is focused
- **THEN** the container smoothly animates between collapsed and expanded states using a shared non-bouncy spring across the external header `AnimatedVisibility`, the tray `AnimatedContent` + `SizeTransform`, the corner radius morph (`26dp` collapsed ↔ `22dp` expanded), and the hoisted toggle button rotation/color/shape state

#### Scenario: Subtask editor pane is unaffected
- **WHEN** the user creates or edits a subtask inside the task editor sheet
- **THEN** no collapsible `"Organize"` container is shown around its Priority, Reminder, or Attachments rows

### Requirement: Collapsed single-row semantic squircle summary
When collapsed, the metadata container SHALL display a single non-wrapping, non-scrolling summary row at every window width (including `360dp`). The 4 base slots (`Category`, `Priority`, `Reminder`, `Attachments`) SHALL always be visible in fixed order, while conditional slots (`Section`, `Periodicity`) SHALL appear only when active as `2dp`-connected mini-squircles beside their parent indicator.

#### Scenario: Active indicators use semantic squircle styling
- **WHEN** a top-level task has a custom-colored category, a priority, a reminder, and attachments and the metadata container is collapsed
- **THEN** the summary row displays `10dp` squircle tonal containers: Category tinted with its accent color (or `secondaryContainer` / `onSecondaryContainer` for a default category with no custom color), Priority tinted with the priority's accent color over its low-alpha container, Reminder in `tertiaryContainer` / `onTertiaryContainer`, and Attachments with its file count in `secondaryContainer` / `onSecondaryContainer`

#### Scenario: Unset base slots remain visible and muted
- **WHEN** a top-level task has no priority, no reminder, and no attachments and the metadata container is collapsed
- **THEN** the Category indicator remains highlighted while Priority, Reminder, and Attachments render as bare muted icons without tonal containers, and no Section or Periodicity indicators are shown

#### Scenario: Conditional Section and Periodicity connect to their parent
- **WHEN** a top-level task has a section selected or a periodicity configured on an active reminder and the metadata container is collapsed
- **THEN** the Section icon renders as a `2dp`-connected mini-squircle right after Category in the category's accent fill, and the Periodicity icon renders as a `2dp`-connected mini-squircle right after Reminder in `tertiaryContainer` / `onTertiaryContainer` (outer `10dp` / inner `4dp` corners)

### Requirement: Persisted expansion preference across sessions and hosts
The app SHALL persist a single device-local expanded/collapsed preference for the task editor metadata container, defaulting to expanded on first use. The preference SHALL apply across both task creation and task editing, and SHALL remain synchronized across separate task editor hosts (Tasks and Focus).

#### Scenario: Default state is expanded
- **WHEN** the user opens a top-level task editor before ever toggling the metadata container
- **THEN** the metadata container opens expanded

#### Scenario: Collapsed preference persists across reopen and process restart
- **WHEN** the user collapses the metadata container, closes the sheet, and later opens any top-level task editor (new or existing, from Tasks or Focus)
- **THEN** the metadata container opens collapsed

### Requirement: Edge cases for attachment errors and completed tasks
The collapsible metadata container SHALL keep error feedback visible and avoid extra read-only badges on completed tasks.

#### Scenario: Attachment error auto-expands collapsed container
- **WHEN** an attachment error is reported while the metadata container is collapsed
- **THEN** the container automatically expands for the active error display so the inline error message is immediately visible, without overwriting the user's saved collapsed preference

#### Scenario: Completed task remains collapsible without "Read-only" label
- **WHEN** the user opens a completed top-level task in the editor
- **THEN** the `"Organize"` header displays no `"Read-only"` label or badge, the metadata container remains collapsible, and internal Priority, Reminder, and Periodicity controls keep their disabled read-only behavior

### Requirement: Adaptive behavior across window size classes
The collapsible metadata container and its persisted preference SHALL behave consistently across Compact (`360dp`), Medium, Expanded (side sheet `≥840dp`), and Large (`DockedPane` `≥1200dp`) window sizes, adding pointer and keyboard affordances where available.

#### Scenario: Pointer hover, tooltips, and keyboard focus
- **WHEN** the user hovers over a collapsed indicator slot with a pointer or navigates the header by keyboard
- **THEN** a descriptive tooltip states the slot's current value (or unset state), the header shows a clear hover/focus state, and pressing Enter or Space toggles the container

#### Scenario: Compact 360dp layout fits without clipping or wrapping
- **WHEN** a top-level task with category, section, priority, reminder, periodicity, and attachments is rendered at `360dp` width with metadata collapsed
- **THEN** all summary indicators and the trailing toggle button fit on a single row with no wrapping, horizontal scroll, or clipping
