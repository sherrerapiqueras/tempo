# Design: Fix Streak Pill Wrapping & Alignment (`HabitHistoryView`)

## Root Cause

1. `maxLabelWidth` was unconditionally `maxWidth * 0.5f`, forcing long recovering labels (e.g. `"💪 1 día de racha, ¡sigue así!"`) to wrap onto 2 lines even when a 3-day habit only used ~36dp of dot width.
2. `rememberStreakLabelUiModel` measured candidates with unconstrained `maxLines = 1`. When coerced down to `maxLabelWidth`, `minWidth` equaled `maxLabelWidth` even though the wrapped text was narrower on both lines, creating dead left padding. Combined with `Alignment.CenterEnd` / `TextAlign.End`, the wrapped second word looked orphaned on the right.

## Solution

1. **Dynamic `maxLabelWidth`:**
   Compute `dotsNaturalWidth = DotSize * dateRange.size + DotSpacing * (dateRange.size - 1)` (or `0.dp` when empty) and `halfWidth = maxWidth * STREAK_LABEL_MAX_WIDTH_FRACTION`:
   ```kotlin
   val maxLabelWidth =
       if (dotsNaturalWidth < halfWidth) {
           (maxWidth - dotsNaturalWidth - STREAK_DOT_ROW_GAP).coerceAtLeast(halfWidth)
       } else {
           halfWidth
       }
   ```
   - When dots fit in less than 50%, the pill reclaims unused space (never crowding the dots or removing the `8.dp` gap).
   - When dots need 50% or more, the existing 50% cap remains unchanged (preserving `#687` full-window toggle stability and 2x font-scale dot visibility).
2. **Constrained widest-line `pillWidth` measurement:**
   Move `rememberStreakLabelUiModel` inside `BoxWithConstraints` so it receives `maxLabelWidth`, merges the text style with `LocalTextStyle.current.merge(MaterialTheme.typography.labelSmall).copy(textAlign = TextAlign.Center)`, computes exact `horizontalPaddingPx`, and measures each candidate (`noStreakText`, `streakText`, `toggledStreakText`) with `Constraints(maxWidth = maxTextWidthPx)` via `measureMaxLineWidthPx` (`maxIntrinsicWidth` for 1-line candidates and widest `lineRight - lineLeft` for wrapped candidates, plus 2px headroom). The resulting fixed `pillWidth` keeps toggle width transitions stable AND eliminates dead horizontal padding when wrapped.
3. **Centered wrapped alignment & balanced padding:**
   Use `Box(Modifier.width(width), contentAlignment = Alignment.Center)` and `Text(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp))` with `TextAlign.Center` while keeping the `Surface` flush at the end of the outer `Row`. This ensures `size.width == multiParagraph.width` (`didOverflowWidth == false`) while hugging the widest rendered line.

## Invariants

- Dot visibility invariant: `dotsNaturalWidth + STREAK_DOT_ROW_GAP + maxLabelWidth <= maxWidth` whenever `dotsNaturalWidth + STREAK_DOT_ROW_GAP <= halfWidth` (and `maxLabelWidth == halfWidth` otherwise).
- Toggle stability invariant (`#687`): `pillWidth` still considers `noStreakText`, `streakText`, and `toggledStreakText` together under the exact same `maxTextWidthPx` constraint.
- Adaptive behavior: identical rule across compact, medium, and expanded widths.
- Transaction/scheduler boundaries: UI-only change; none affected.
