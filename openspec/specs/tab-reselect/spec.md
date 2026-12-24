# tab-reselect Specification

## Purpose
Defines what tapping the already-open top-level tab does.

## Requirements

### Requirement: Reselecting Tasks shows the default category
When the Tasks tab is open and the user taps it again in the navigation bar or rail, the Tasks screen SHALL select the default category. If no category is marked default, it SHALL select the first category. Tapping another tab SHALL navigate to it as before.

#### Scenario: Browsing another category
- **WHEN** Tasks shows a category other than the default and the user taps the Tasks tab
- **THEN** the default category is selected and its chip is scrolled into view

#### Scenario: Already on the default category
- **WHEN** Tasks already shows the default category and the user taps the Tasks tab
- **THEN** nothing changes

#### Scenario: No default category
- **WHEN** no category is marked default and the user taps the open Tasks tab
- **THEN** the first category is selected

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
