# habit-chain-sheet Specification

## Purpose

Centralizes habit-chain member management inside the habit chain editor sheet with full-width connected rows, unified icon avatars across create and edit modes (dashed borders for drafts), an Option B slide-in add-habit picker for existing and new habits, Option B horizontal slide navigation with predictive-back peeking, and in-memory draft habits during chain creation.

## Requirements

### Requirement: Full-width Habits section in the chain editor sheet
The habit chain editor sheet SHALL display its Habits section above Reminder and History, spanning the sheet's full content width without the 48dp left property gutter. When populated, its header SHALL align with adjacent editor property rows (icon, title, count badge, and `+ Add` button), displaying `completed/total` on persisted chains and total count only while creating a new chain. Every member row SHALL use the same 48dp leading slot with a 36dp circular tinted icon avatar across both create and edit modes; draft habits SHALL use a soft dashed circle border, existing members in create mode SHALL use a solid non-toggleable border, and persisted-chain members SHALL expose a completion checkbox.

#### Scenario: New chain with zero habits
- **WHEN** the user opens the habit chain editor with zero selected habits
- **THEN** the sheet shows a single property row with the habits icon and a tonal `+ Add habits` button

#### Scenario: Chain with one or more habits
- **WHEN** the user opens a habit chain editor that has at least one member habit
- **THEN** the sheet shows an aligned header (icon, title, count badge, and `+ Add` button) above full-width connected habit rows with unified 36dp circular icon avatars

#### Scenario: Creating a chain with existing and draft habits
- **WHEN** the user creates a new unsaved chain containing existing and draft habits
- **THEN** the header badge displays only the total member count, existing rows show a solid non-toggleable icon avatar, and draft rows show a soft dashed icon avatar alongside the draft badge

#### Scenario: Drag handle shown only when reorderable
- **WHEN** the habit chain editor lists exactly one member habit
- **THEN** no drag handle is rendered on that row

#### Scenario: Reorder chain habits inside the editor
- **WHEN** a chain has two or more habits and the user long-press drags a habit row to a new position
- **THEN** the member order updates in place (persisted via autosave on saved chains or updated in draft order on unsaved chains)

### Requirement: Slide-in add-habit picker for existing and new habits
Tapping `+ Add` inside the habit chain editor SHALL slide horizontally to a dedicated add-habit picker pane using the shared Option B header when unassigned `BUILD` habits exist, presenting a prominent `+ Create new habit` card above connected multi-select rows for candidate existing `BUILD` habits and a pinned `Done` button. Habits that already belong to another habit chain MUST be excluded from the picker candidates and rejected from being added to a second chain. When no unassigned `BUILD` habits are available, tapping `+ Add` SHALL slide directly to the new habit creation form.

#### Scenario: Slide to add-habit picker with available BUILD habits
- **WHEN** the user taps `+ Add` and at least one unassigned `BUILD` habit exists
- **THEN** the sheet slides horizontally to the add-habit picker pane showing the Option B back header, a `+ Create new habit` card, connected rows for available `BUILD` habits (with a reminder-cleared hint when applicable), and a `Done` button

#### Scenario: Toggle existing BUILD habits in place for multi-selection
- **WHEN** the user taps an available `BUILD` habit row inside the add-habit picker pane
- **THEN** the row remains in place and toggles between unlinked (connected shape, neutral surface, circular `+` button) and linked (rounded-pill Material 3 Expressive shape, selected container color, circular checkmark button without text labels), adding or removing the habit from the chain immediately

#### Scenario: Add an existing BUILD habit with an individual reminder
- **WHEN** the user taps an available `BUILD` habit row that currently has an individual reminder
- **THEN** the row displays a reminder-cleared hint and the clear-reminders confirmation dialog is shown before adding the habit and clearing its reminder

#### Scenario: Exclude habits already assigned to another chain
- **WHEN** a `BUILD` habit already belongs to another habit chain and the user opens the add-habit picker
- **THEN** that habit does not appear as a candidate row in the picker

#### Scenario: No existing BUILD habits available
- **WHEN** the user taps `+ Add` and no unassigned `BUILD` habits exist (including when all `BUILD` habits already belong to other chains)
- **THEN** the editor slides horizontally directly to the new habit creation form

### Requirement: Option 2A habit row controls inside the chain editor
Each habit row inside the habit chain editor SHALL open that habit's editor via horizontal slide when tapped, and SHALL provide a trailing remove (`×`) button to unlink the habit in one tap.

#### Scenario: Unlink a non-final habit from a chain
- **WHEN** a chain has two or more habits and the user taps the trailing `×` button on one row
- **THEN** the habit is removed from the chain without deleting the habit itself

#### Scenario: Attempt to remove the last habit from a saved chain
- **WHEN** the user taps `×` on the only remaining habit of a persisted chain
- **THEN** the empty-chain confirmation dialog is shown before removing the habit or deleting the chain

#### Scenario: Tap a habit row to edit it
- **WHEN** the user taps the body of a habit row inside the chain editor
- **THEN** pending chain edits are flushed and the sheet slides horizontally to that habit's editor

### Requirement: Horizontal slide navigation with Option B header and predictive back
Navigating between a habit chain and any member or new habit SHALL slide horizontally side by side within the same sheet or docked pane, using a shape-reactive circular back button aligned to the 48dp icon rail and no straight divider line.

#### Scenario: Slide to habit entered from chain
- **WHEN** the user opens a member habit or `+ Create new habit` from the chain editor
- **THEN** the sheet slides horizontally to the habit view showing the circular `←` button, contextual eyebrow label, and parent chain title without a divider line

#### Scenario: Predictive back peeks to parent chain
- **WHEN** the user is inside a habit entered from the chain editor with no text field focused and performs a Back gesture
- **THEN** the habit pane follows the gesture to peek the chain editor underneath, restores on cancel, and returns to the chain editor on commit

#### Scenario: Direct entry from HabitChainCard keeps Back closing the sheet
- **WHEN** the user taps a habit directly on `HabitChainCard`
- **THEN** the habit editor opens with the Option B header to slide to the parent chain on tap, while system Back closes the entire sheet directly

#### Scenario: Keyboard-first back dismissal
- **WHEN** a text field inside a chained habit has focus and the user invokes Back
- **THEN** focus is cleared and the keyboard closes before returning to the chain or dismissing the sheet

#### Scenario: Scrim tap, swipe down, or Escape closes entire sheet
- **WHEN** the user taps the scrim, swipes down, or presses Escape from either pane
- **THEN** autosave is flushed (or unsaved changes confirmed) and the entire sheet closes

#### Scenario: Deleting a chained habit
- **WHEN** the user confirms deletion of a habit entered from the chain editor
- **THEN** the habit is deleted and the sheet slides back to the chain editor; if opened directly, the sheet closes

### Requirement: Draft habits during new unsaved chain creation
When creating a new unsaved habit chain, the editor SHALL support adding, editing, reordering (interleaved with existing `BUILD` habits), and removing in-memory draft habits before saving the chain atomically.

#### Scenario: Save new chain with interleaved existing and draft habits
- **WHEN** the user creates a new chain containing both existing `BUILD` habits and draft habits in a custom order and confirms save
- **THEN** the draft habits and chain are persisted atomically in the chosen order with the chain's color applied and no individual reminders

#### Scenario: Cancel new chain with draft habits
- **WHEN** the user cancels or discards a new unsaved chain that contains draft habits
- **THEN** no draft habits or chain rows are created in storage
