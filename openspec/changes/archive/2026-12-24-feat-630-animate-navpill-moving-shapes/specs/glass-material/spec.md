# Spec Delta

## MODIFIED Requirements

### Requirement: The selected tab shows its name
On the bottom navigation bar the selected tab SHALL be highlighted by a single moving primary-coloured pill that glides elastically from the previous tab's bounds to the newly selected tab as it widens to show its name beside the icon; unselected tabs SHALL stay icons. Rails SHALL use the same moving primary-coloured indicator vertically between slots, hiding it smoothly when no tab is selected.

#### Scenario: Switching tabs
- **WHEN** the user goes from Tasks to Routines on the bottom bar
- **THEN** the primary indicator stretches and glides from the Tasks slot to the Routines slot while Tasks shrinks back to an icon and Routines widens to show its name

#### Scenario: Switching tabs on a rail
- **WHEN** the user switches between tabs on a compact or expanded floating rail
- **THEN** the primary indicator stretches and glides vertically from the previous slot to the newly selected slot

#### Scenario: Selecting Settings on a rail
- **WHEN** the user opens Settings from a floating rail so no navigation tab is selected
- **THEN** the moving primary indicator hides cleanly without leaving a stuck highlight on the previous tab

#### Scenario: A focus session is running
- **WHEN** a session is running and the user is on Focus
- **THEN** Focus is the ordinary selected tab, like any other
- **WHEN** the user moves to another tab
- **THEN** the primary indicator moves to the newly selected tab and the session pill takes the Focus slot, showing its countdown wherever the bar has room for it
