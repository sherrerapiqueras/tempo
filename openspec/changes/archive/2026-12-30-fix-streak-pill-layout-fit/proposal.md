# Proposal: Fix Streak Pill Wrapping & Alignment in `HabitHistoryView`

## Why

During manual verification on Pixel 7, the encouraging recovering-streak label introduced in `#422` (for example, `"💪 1 día de racha, ¡sigue así!"`) wrapped awkwardly onto two lines with a right-aligned orphan word and dead horizontal space on the left — even when only 3 history dots were rendered and plenty of horizontal space remained in the row.

Two root causes in `HabitHistoryView.kt` produced this layout defect:
1. `maxLabelWidth` was statically capped at `50%` of the row width regardless of how few dots were actually needed.
2. `minWidth` measured each candidate label with unconstrained `maxLines = 1` and then coerced it up to `maxLabelWidth`, while aligning the text to `TextAlign.End` / `Alignment.CenterEnd`, leaving excessive left padding and an unbalanced wrapped second line.

## What Changes

- Compute `maxLabelWidth` dynamically based on the dot row's natural width (`dotsNaturalWidth`): when dots need less than 50% of the row, allow the streak pill to use the remaining free width (`maxWidth - dotsNaturalWidth - STREAK_DOT_ROW_GAP`, at least `halfWidth`); when dots fill 50% or more, preserve the existing 50% cap.
- Measure candidate labels (`noStreakText`, `streakText`, `toggledStreakText`) constrained to `maxTextWidthPx` and derive `minWidth` from the widest actually rendered line width so the pill hugs wrapped text tightly without dead space.
- Center wrapped text inside the pill (`Alignment.Center` + `TextAlign.Center`) while keeping the pill `Surface` flush with the right edge of the outer row.
- Refine pill padding slightly (`10.dp` horizontal, `4.dp` vertical) for cleaner breathing room.
- Add Light/Dark debug previews covering recovering streak labels (3-day short row and 21-day full row) and an instrumented test asserting single-line rendering when few dots leave room in the bottom-sheet row.

### Non-Goals

- Changing streak calculation, grace-day rules (`#422`), or localized recovering copy.
- Removing the 50% cap when dots fill half or more of the row (preserves `#687` dot stability and large-font-scale dot visibility).
- Changing dot sizing, spacing, or tier colors (`#547`).

### Adaptive Behavior

Compact, medium, and expanded widths all benefit from the same dynamic width rule: whenever the dot row uses less than 50% of the available container width, the streak pill reclaims the unused space to avoid unnecessary wrapping; at narrow widths or full 21-day windows, the pill stays capped at 50% with tight centered wrapping.

## Capabilities

### New Capabilities

- None.

### Modified Capabilities

- `habit-history-layout-stability`: Allow the streak pill to use unused horizontal row space when fewer dots are rendered, size wrapped pills tightly to their widest rendered line, and center multi-line text while staying flush with the row end.

## Impact

- `app/src/main/java/com/mandrecode/tempo/features/routines/presentation/components/sections/HabitHistoryView.kt`
- `app/src/debug/java/com/mandrecode/tempo/features/routines/presentation/components/sections/HabitHistoryViewPreviews.kt`
- `app/src/androidTest/java/com/mandrecode/tempo/features/routines/presentation/components/HabitHistoryViewTest.kt`
- Stacked PR targeting `chore/698-migrate-rounded-material-icons` (`#704`)
