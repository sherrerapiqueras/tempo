# Delta Specification: Habit History Layout Stability

## ADDED Requirements

### Requirement: Streak pill uses available row space without awkward wrapping
The system SHALL allow the streak pill in `HabitHistoryView` to grow beyond 50% of the row width when the visible dot row naturally occupies less than half the width, while preserving the 50% cap when dots fill half or more of the row. When the label wraps onto multiple lines, the pill SHALL hug the widest rendered line and center the text inside the pill while remaining flush with the row end.

#### Scenario: Short history leaves room for recovering streak label
- **WHEN** `HabitHistoryView` renders a recovering streak label with a short history (e.g., 3 dots) inside a bottom-sheet row where sufficient free width exists
- **THEN** the streak pill may expand past 50% of the row width to fit the label on a single line without overflow

#### Scenario: Full history or large font scale forces wrapping
- **WHEN** the dot row occupies half or more of the row width or the label still exceeds `maxLabelWidth`
- **THEN** the pill stays capped at `maxLabelWidth`, sizes tightly to the widest wrapped line rather than leaving dead left padding, and centers the wrapped text inside the pill
