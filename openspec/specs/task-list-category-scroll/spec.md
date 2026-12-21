# task-list-category-scroll Specification

## Purpose
Defines how the Tasks screen's vertical task list manages its scroll position across category switches, same-category updates, and top-level tab round-trips.

## Requirements

### Requirement: Switching categories starts the task list at the top
When the Tasks screen displays a different category's tasks — whether triggered by tapping the open Tasks tab to jump to the default category, tapping a category chip, deleting the active category, or restoring a deleted category — the vertical task list SHALL start at the top (first item, zero scroll offset). It SHALL NOT retain the previous category's scroll offset, chase a shared group/completed/section item key into the middle of the new category, or animate structural rows across categories.

#### Scenario: Jump to favorite category via Tasks tab and return to previous category
- **WHEN** the user scrolls down in a non-default category, taps the Tasks tab to go to the default category, and then switches back to the previous category
- **THEN** both the default category and the previous category open at the top of their task lists

#### Scenario: Categories share group or completed separator keys
- **WHEN** the user is viewing a category whose top visible item is a shared structural key (such as an active date/priority group header or the Completed separator) and switches to another category where that same structural key appears further down the list
- **THEN** the new category opens at its first item rather than jumping down to the shared key

#### Scenario: Asynchronous task loading after category selection
- **WHEN** `selectedCategoryId` updates before the new category's filtered tasks finish computing and the new category's tasks arrive in a subsequent state emission
- **THEN** the task list mounts at the top once the new category's tasks arrive, without anchoring on any key from the previous category

#### Scenario: Switching through an empty favorite category and back
- **WHEN** the user scrolls down in a populated category, taps the Tasks tab to jump to an empty default category (showing the empty state), and then returns to the previous category
- **THEN** the previous category opens at the top of its task list

#### Scenario: Section shortcuts on Large and up windows follow the new category's list
- **WHEN** on a Large or Extra-large window the user switches to a category with sections
- **THEN** the list starts at the top, the first section shortcut is checked, and tapping a shortcut scrolls the newly displayed category's list

### Requirement: Staying in the same category preserves scroll position
While the Tasks screen remains on the same category, in-category list updates, configuration changes, and round-trips to another top-level tab SHALL preserve the current scroll position. Returning to the Tasks tab on a *different* category than the one previously saved SHALL discard the stale scroll offset and start at the top.

#### Scenario: Reselecting Tasks while already on the default category
- **WHEN** the user is scrolled down in the default category and taps the Tasks tab again
- **THEN** the category does not change and the scroll position stays where it was

#### Scenario: Completing a task within the same category
- **WHEN** the user checks off a task in the current category
- **THEN** the viewport hold keeps the list at its current position rather than jumping to the top or following the task to the Completed section

#### Scenario: Switching to another top-level tab and returning to the same category
- **WHEN** the user scrolls down in a category, switches to Routines or Focus, and returns to Tasks on that same category
- **THEN** the task list restores its previous scroll position

#### Scenario: Returning from another top-level tab on a different category
- **WHEN** the user scrolls down in category A, switches to another tab, and returns to Tasks with category B selected
- **THEN** category B starts at the top rather than inheriting category A's saved scroll offset
