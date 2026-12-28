# Proposal

GitHub Issue: https://github.com/sherrerapiqueras/tempo/issues/661 (follow-up to #633 / #662)

## Why

After centralizing task subtask management inside `TaskBottomSheet` (#633 / #662), Habit Chains in Routines remain inconsistent and cramped: `HabitChainCard` still renders an inline `AddHabitRow`, and `HabitMultiSelector` inside the chain bottom sheet sits indented behind `EditorPropertyRow`'s 48dp leading gutter, squeezing habit titles on `360dp` screens. Extrapolating the connected-group and in-sheet horizontal slide pattern to Habit Chains gives Routines a cleaner card and a full-width, consistent editing experience.

## What Changes

- **Remove inline add-habit row from `HabitChainCard`:** Delete `AddHabitRow` and the `onAddHabit` parameter from `HabitChainCard` so chain membership is managed exclusively inside the HabitChain bottom sheet.
- **Connected-group rows on `HabitChainCard` (C2):** Display a chain's habit rows using `CardGroupPosition` and `ConnectedCardGap` so outer rows keep rounded corners and interior joins use tighter corners with a narrow seam, matching `TaskCard` subtasks.
- **Full-width Habits section in the HabitChain bottom sheet:** Keep the section positioned above Reminder and History, remove the 48dp left indentation on the habit list, and align the header (`EditorPropertyRow` with icon, "Habits" title, `completed/total` count badge, and shape-reactive `+ Add` action).
- **Single collapsible `+ Add` picker (Option 2):** Tapping `+ Add` expands an inline tonal panel offering available `BUILD` habits as quick-add chips alongside a `+ Create new habit` CTA. When no existing `BUILD` habits are available, tapping `+ Add` slides directly to the new habit form.
- **Habit row controls at `360dp` (Option 2A):** Drag handle shown only when there are 2+ members, leading completion checkbox (persisted chain) or color dot (new chain / draft), habit title (plus optional `Draft` badge), and trailing `×` button to unlink in one tap. Tapping the row slides horizontally into the habit editor.
- **Shared horizontal slide + Option B header with Predictive Back peeking:** Extract `EditorSlideContainer` and `EditorSlideBackHeader` from `TaskBottomSheetSubtaskSlide.kt` into `core/ui/editor/` so Tasks and Routines share identical side-by-side slide transitions, Option B circular press-reactive back headers (no straight divider), live Predictive Back peeking, and keyboard-first Back dismissal.
- **Draft habits during new chain creation:** Allow adding, editing, toggling (where applicable), reordering (interleaved with existing habits), and removing in-memory `DraftHabit` entries while creating a new unsaved chain, persisting everything atomically inside a Room transaction on save.

## Non-goals

- Allowing `QUIT` habits inside habit chains (existing `BUILD`-only invariant stays enforced).
- Supporting multi-level nested chains.
- Changing notification live-continuation behavior for active habit chains.
- Changing task/subtask behavior in `:app/features/tasks` beyond reusing the extracted `core/ui/editor/` slide container and header.

## Capabilities

### New Capabilities
- `habit-chain-sheet`: Full-width habits management, collapsible `+ Add` picker for existing `BUILD` and new habits, Option 2A row controls, in-sheet horizontal slide navigation with Option B header and predictive-back peeking, and draft habits for unsaved chains.

### Modified Capabilities
- `habit-card-layout`: Removes the trailing `"Add habit"` row from `HabitChainCard`.
- `connected-groups`: Extends connected-group row geometry to habit chain rows on `HabitChainCard` and inside the HabitChain bottom sheet.

## Impact

- Shared UI: `app/src/main/java/com/mandrecode/tempo/core/ui/editor/` (extracted slide container and Option B back header reused by Tasks and Routines).
- Routines domain/data: `HabitChainRepository` transaction helper, `CreateOrUpdateHabitChainUseCase` (atomic creation of draft habits + chain creation/update), pure-Kotlin `DraftHabit` model.
- Routines presentation/UI: `RoutinesContract`, `RoutinesViewModel*`, `RoutinesScreen`, `RoutinesContent`, `HabitBottomSheet*`, `HabitChainCard`, `values/strings.xml`, `values-es/strings.xml`.
- Tests: unit tests for `CreateOrUpdateHabitChainUseCase` and `RoutinesViewModel`, updated `CompactHabitCardsTest` and `HabitBottomSheetTest`, new `HabitChainSheetTest`.
