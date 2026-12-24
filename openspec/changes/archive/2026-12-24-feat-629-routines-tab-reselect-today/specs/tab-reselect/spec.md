# Spec Delta

## ADDED Requirements

### Requirement: Reselecting Routines shows today
When the Routines tab is open and the user taps it again in the navigation bar or rail, the Routines screen SHALL select today's date and show today's routines.

#### Scenario: Browsing another day
- **WHEN** Routines shows a day other than today and the user taps the Routines tab
- **THEN** today is selected in the day filter and the timeline shows today's routines

#### Scenario: Already on today
- **WHEN** Routines already shows today and the user taps the Routines tab
- **THEN** nothing changes

#### Scenario: Reselecting after midnight
- **WHEN** the date has rolled over past midnight while Routines remained open on the previous day and the user taps the Routines tab
- **THEN** the new current day is selected and the timeline updates to show its routines

### Requirement: Reselecting Focus does nothing
Tapping the open Focus tab SHALL NOT navigate or change what the tab shows.

#### Scenario: Reselect Focus
- **WHEN** Focus is open and the user taps the Focus tab
- **THEN** the screen is unchanged

## REMOVED Requirements

### Requirement: Reselecting other tabs does nothing
**Reason**: Routines now resets to today on reselect instead of doing nothing.
**Migration**: Covered by "Reselecting Routines shows today" and "Reselecting Focus does nothing".
