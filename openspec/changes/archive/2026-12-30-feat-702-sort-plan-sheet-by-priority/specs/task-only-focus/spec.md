# Spec Delta

## ADDED Requirements

### Requirement: Planning sheet orders undated tasks by priority
The Focus planning sheet SHALL order top-level tasks by priority from highest to lowest (`HIGH`, `MEDIUM`, `LOW`), with tasks without a priority placed last. Ties SHALL break deterministically by manual rank, then stable global identifier, then local identifier. Nested subtasks SHALL retain their manual rank order regardless of subtask priority. Priority-first ordering SHALL remain in effect while the sheet is open across planning, unplanning, and live task edits.

#### Scenario: Mixed priorities and unprioritized tasks
- **WHEN** the planning sheet opens with undated tasks having `LOW`, unset, `HIGH`, and `MEDIUM` priorities
- **THEN** the tasks appear in the order `HIGH`, `MEDIUM`, `LOW`, unset

#### Scenario: Tie-breaking within the same priority and among unprioritized tasks
- **WHEN** multiple undated tasks share the same priority or all have no priority
- **THEN** those tasks are ordered deterministically by manual rank, then global identifier, then local identifier

#### Scenario: Subtasks keep manual rank order
- **WHEN** an undated parent task has subtasks with mixed priorities and distinct ranks
- **THEN** its subtasks remain ordered by manual rank, global identifier, and local identifier regardless of subtask priority

#### Scenario: Live priority edits and unplanning preserve priority order
- **WHEN** the planning sheet is open and a pinned task has its priority updated, is planned, or is unplanned
- **THEN** the tasks remain ordered by priority from highest to lowest (with unset last) and deterministic tie-breaking within each section
