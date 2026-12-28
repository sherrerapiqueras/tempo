# modal-sheet-dismissal Specification

## Purpose

Define observable dismissal and scroll-cooperation behavior for Tempo's shared modal sheets across directions (bottom, top, and end) and window size classes.

## Requirements

### Requirement: Scrollable modal sheets cooperate with drag-to-dismiss
Shared modal sheets SHALL allow inner scrollable content to scroll normally while allowing drag-to-dismiss once the scroll reaches the dismissal boundary, without requiring callers to opt in individually.

#### Scenario: Scrolling away from or before the boundary does not move the sheet
- **WHEN** a user drags inside scrollable content of a bottom sheet while the content is not yet at the top edge
- **THEN** the content scrolls normally and the sheet remains at its resting position

#### Scenario: Dragging continuously past the top boundary hands off to sheet dismissal
- **WHEN** a user slowly drags downward inside scrollable content of a bottom sheet and crosses past the top edge without lifting their finger
- **THEN** leftover downward drag transitions continuously into moving the bottom sheet toward dismissal

#### Scenario: Dragging back toward open restores the sheet before scrolling content
- **WHEN** a bottom sheet has been dragged partially toward dismissal and the user reverses direction upward
- **THEN** the sheet moves back to its resting position before inner content resumes scrolling

#### Scenario: Fast fling momentum to the boundary does not dismiss the sheet
- **WHEN** a user performs a fast downward fling inside scrolled content that reaches the top edge via fling momentum
- **THEN** the scroll stops at the top edge and the sheet remains open at its resting position

#### Scenario: Top sheets mirror boundary handoff in the opposite direction
- **WHEN** a user slowly drags upward past the bottom edge of scrollable content inside a top modal sheet
- **THEN** the top sheet moves upward toward dismissal, and reversing downward restores the sheet to rest before inner content resumes scrolling

### Requirement: Non-scrollable areas and drag handles dismiss via drag
Shared modal sheets SHALL support dragging directly on non-scrollable regions and on the drag handle to dismiss the sheet, while preserving priority for inner interactive drag gestures.

#### Scenario: Non-scrollable sheet body dismisses on drag while taps keep working
- **WHEN** a user drags downward across a non-scrollable bottom sheet (or a header or footer outside the scrollable region) past the dismiss threshold
- **THEN** the sheet dismisses, while tapping rows or buttons continues to trigger their actions normally

#### Scenario: Drag handle dismisses even when content is scrolled
- **WHEN** inner scrollable content is scrolled partway down and the user drags downward starting from the 48dp drag handle
- **THEN** the sheet follows the handle drag toward dismissal directly without scrolling content first

#### Scenario: Child reorder drag gestures keep priority
- **WHEN** a user drags a child drag handle (such as section reorder handles or long-press subtask/chain reorder rows) inside a modal sheet
- **THEN** the child reorder interaction handles the drag and the sheet remains at its resting position

### Requirement: Mouse-wheel scrolling does not dismiss modal sheets
Shared modal sheets SHALL NOT be dragged or dismissed by mouse-wheel scroll events reaching a scroll boundary.

#### Scenario: Wheel scroll at boundary leaves sheet open
- **WHEN** a user scrolls past the dismissal boundary using a mouse wheel rather than a touch or stylus pointer
- **THEN** the sheet remains at its resting position and does not dismiss

### Requirement: Dismiss threshold scales with sheet extent and supports velocity dismissal
Shared modal sheets SHALL stay single-detent (open or dismissed), evaluate distance dismissal against the sheet's own measured extent capped at 128dp, support intentional fling-velocity dismissal at 400dp/s, and continue to guard unsaved changes.

#### Scenario: Short sheet dismisses at 30% of its own height
- **WHEN** a user slowly drags a short bottom sheet past 30% of the sheet's measured height and releases
- **THEN** the sheet dismisses even when 30% of the window height has not been reached

#### Scenario: Tall sheet caps distance threshold at 128dp
- **WHEN** a user slowly drags a tall bottom sheet past 128dp and releases
- **THEN** the sheet dismisses even if 128dp is less than 30% of the sheet's height

#### Scenario: Intentional dismiss fling closes sheet; cancel fling restores it
- **WHEN** a sheet has been dragged past rest and the user releases with a dismiss-direction velocity of at least 400dp/s
- **THEN** the sheet dismisses; when released with an open-direction velocity of at least 400dp/s, the sheet restores even if past the distance threshold

#### Scenario: Dirty sheet still requires discard confirmation
- **WHEN** a user drags or flings a modal sheet with unsaved changes past the dismissal criteria
- **THEN** the sheet restores to its open position and shows the discard confirmation dialog

### Requirement: Modal sheet gesture behavior respects adaptive window classes
Shared modal sheets SHALL apply cooperative scroll-and-drag dismissal consistently across window sizes where modal sheets are presented, while leaving docked panes unchanged.

#### Scenario: Compact, medium, and expanded windows get cooperative modal dismissal
- **WHEN** a modal sheet is shown below the 1200dp docked-pane breakpoint (or explicitly placed as a modal sheet on any window size)
- **THEN** cooperative nested-scroll and body drag dismissal apply with the mouse-wheel guard active

#### Scenario: Large-window docked panes remain non-draggable
- **WHEN** an editor sheet is presented as a docked pane at 1200dp width or wider
- **THEN** the docked pane has no drag-to-dismiss gesture and keeps its existing predictive-back and dismiss controls
