# habit-history-layout-stability Specification

## Purpose
Define the layout-stability guarantees for the habit history dot row, so it does not jump or change truncation when a completion toggle updates the streak label in constrained, full-capacity layouts.
## Requirements
### Requirement: Full-capacity history row remains stable on completion toggle
The system SHALL keep the habit history dot row visually stable when a completion toggle updates the streak label in constrained/full-capacity layouts.

#### Scenario: Toggling completion in a full-capacity row
- **WHEN** the history row is rendered at dot capacity and the user marks the habit complete (or incomplete) from the bottom sheet
- **THEN** the dot layout does not jump or shift due to transient streak-label size changes
- **AND** truncation state (including ellipsis presence) does not flip solely because of that transition

### Requirement: Bottom-sheet row alignment remains unchanged
The system SHALL preserve the existing right-edge alignment behavior of the streak pill in bottom-sheet row context.

#### Scenario: History row inside habit bottom sheet composition
- **WHEN** `HabitHistoryView` is rendered in the icon + weighted-column row used by `HabitBottomSheet`
- **THEN** the streak pill remains flush with the row end as established by #681

### Requirement: Preview surfaces cover the regression case
The system SHALL provide debug previews that explicitly show the full-capacity before/after toggle states used to validate this bug fix.

#### Scenario: Developer validates #687 visually
- **WHEN** a developer opens habit history previews in Android Studio
- **THEN** they can inspect paired full-row states (before and after completion toggle) without manually constructing runtime data

### Requirement: Streak pill uses available row space without awkward wrapping
The system SHALL allow the streak pill in `HabitHistoryView` to grow beyond 50% of the row width when the visible dot row naturally occupies less than half the width, while preserving the 50% cap when dots fill half or more of the row. When the label wraps onto multiple lines, the pill SHALL hug the widest rendered line and center the text inside the pill while remaining flush with the row end.

#### Scenario: Short history leaves room for recovering streak label
- **WHEN** `HabitHistoryView` renders a recovering streak label with a short history (e.g., 3 dots) inside a bottom-sheet row where sufficient free width exists
- **THEN** the streak pill may expand past 50% of the row width to fit the label on a single line without overflow

#### Scenario: Full history or large font scale forces wrapping
- **WHEN** the dot row occupies half or more of the row width or the label still exceeds `maxLabelWidth`
- **THEN** the pill stays capped at `maxLabelWidth`, sizes tightly to the widest wrapped line rather than leaving dead left padding, and centers the wrapped text inside the pill

