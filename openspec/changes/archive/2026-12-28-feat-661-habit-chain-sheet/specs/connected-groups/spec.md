## ADDED Requirements

### Requirement: Habit chain rows form connected groups
Habit rows on `HabitChainCard` and inside the habit chain editor sheet SHALL form a single connected run: the first and last rows keep rounded outer corners, interior joins use tighter corners, and consecutive rows are separated by a narrow seam. A single habit row keeps rounded corners on all sides.

#### Scenario: Multiple habits on HabitChainCard or chain sheet
- **WHEN** a habit chain with three habits is rendered on `HabitChainCard` or inside the chain editor sheet
- **THEN** the first and third rows have rounded outer corners, the middle row has tight top and bottom corners, and consecutive rows sit a narrow seam apart

#### Scenario: Single habit in a chain
- **WHEN** a habit chain has exactly one habit
- **THEN** that row keeps rounded corners on all four sides
