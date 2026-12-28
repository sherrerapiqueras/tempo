## REMOVED Requirements

### Requirement: Chain card layout
**Reason**: Issue #661 removes the inline "Add habit" row from `HabitChainCard` and delegates habit addition exclusively to the habit chain editor sheet.
**Migration**: Users open the habit chain editor sheet to add existing or new habits to a chain.

## ADDED Requirements

### Requirement: Chain card layout without inline add-habit row
A habit-chain card SHALL show, top to bottom: its title and optional description, its progress as a short bar with the done/total count beside it, and its habits. Once every habit is done, the bar and count SHALL be replaced by a single "All done" chip. The card SHALL NOT display an "Add habit" row.

#### Scenario: Chain in progress
- **WHEN** some of a chain's habits are done for the selected day
- **THEN** a short progress bar and the done/total count are shown under the title

#### Scenario: Chain all done
- **WHEN** every habit in the chain is done for the selected day
- **THEN** an "All done" chip with the total count is shown instead of the bar and count

#### Scenario: No add-habit row on card
- **WHEN** a habit-chain card is rendered in Routines
- **THEN** no "Add habit" row appears below its habits; habits are added from inside the chain editor sheet
