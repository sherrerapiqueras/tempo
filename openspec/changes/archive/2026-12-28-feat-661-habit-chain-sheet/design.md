# Design

See `proposal.md` for motivation and locked-in user decisions (issue #661, follow-up to #633 / #662).

## Context

- `main` already includes #633 / #662 (`2feff80f`), which introduced `SubtaskSlideContainer` and `SubtaskBreadcrumbHeader` in `features/tasks/presentation/components/TaskBottomSheetSubtaskSlide.kt`.
- In Routines, `HabitChainCard` currently renders an `AddHabitRow` backed by `onAddHabit`, and `HabitBottomSheetChainComponents.kt` indents `HabitMultiSelector` inside `EditorPropertyRow`'s 48dp left gutter.
- `HabitChainRepositoryImpl` and `HabitRepositoryImpl` both inject `TempoDatabase` and use `database.withTransaction`, while `HabitReminderScheduler` schedules/cancels Android `AlarmManager` reminders.
- `HabitChain` stores ordered member references in `habitIds: List<Long>` (no foreign key column on `HabitEntity`).

## Goals / Non-Goals

**Goals:**
- Extract the side-by-side slide transition + live Predictive Back peeking container and Option B circular back header into `core/ui/editor/` for reuse across Tasks and Routines.
- Replace the indented `HabitMultiSelector` with a full-width connected-group section above Reminder and History, with a collapsible `+ Add` inline picker (Option 2) and Option 2A row controls (`drag` when `size > 1`, leading checkbox/dot, title, trailing `×`).
- Support in-memory `DraftHabit` entries interleaved with existing `BUILD` habits during new chain creation, persisted atomically inside one Room transaction.
- Remove `AddHabitRow` / `onAddHabit` from `HabitChainCard` and apply `CardGroupPosition` + `ConnectedCardGap` to its habit rows (C2).

**Non-Goals:**
- Changing the `Habit` / `HabitChain` Room schema or backup DTO format.
- Allowing `QUIT` habits inside chains or supporting nested chains.

## Decisions

1. **Shared slide & Option B header in `core/ui/editor/EditorSlideContainer.kt`:**
   - Move `SubtaskSlideContainer`, `SubtaskSlidePredictiveBackHandler`, `layoutSlidePanes`, and Option B `SubtaskBreadcrumbHeader` from `TaskBottomSheetSubtaskSlide.kt` into `core/ui/editor/EditorSlideContainer.kt`, renamed generically (`EditorSlideContainer`, `EditorSlideBackHeader`).
   - Parameterize `backButtonTestTag` so existing `TASK_SHEET_PARENT_PILL_TEST_TAG` tests stay unchanged while Routines uses `HABIT_SHEET_PARENT_PILL_TEST_TAG`.
   - *Alternative considered:* Duplicating the slide layout inside `features/routines/`. Rejected to avoid divergence in predictive-back peeking, height interpolation, and focus/IME back handling.

2. **Unified ordered member model (`ChainMemberRef` + `DraftHabit`) for chain creation & editing:**
   - Pure-Kotlin domain model `DraftHabit` (`title`, `description`, `icon`, `habitType = HabitType.BUILD`).
   - Presentation model in `RoutinesContract`:
     - `sealed interface ChainMemberRef`: `Existing(habitId: Long)` and `Draft(tempId: Long)`.
     - `HabitDraftItem(tempId, title, description, icon)`.
     - `ChainHabitEditorState(editorSessionId, enteredFromChain, editingHabit, editingDraftTempId, title, description, icon, titleError, descriptionError)`.
   - `HabitFormState` holds `chainMembers: ImmutableList<ChainMemberRef>`, `draftHabits: ImmutableList<HabitDraftItem>`, stashed chain draft fields (`draftChainTitle`, `draftChainDescription`, `draftChainColorKey`, `draftChainIcon`, `draftChainRepeatDays`, `draftChainReminderDate`), and `chainHabitEditor: ChainHabitEditorState?`.
   - *Rationale:* Allows drag-to-reorder to interleave existing and draft habits naturally without inventing negative placeholder IDs in domain models.

3. **Data invariants, idempotency, and transaction boundaries:**
   - **Invariants:**
     - Every chain member (existing or draft) must have `habitType == HabitType.BUILD`.
     - Chained habits always have `reminderDate = null`, `repeatDays = null`, and `colorKey = chain.colorKey`.
     - Clearing reminders and syncing `colorKey` is idempotent: calling save repeatedly with the same members leaves identical DB state.
     - On a saved chain, changing the chain's color or removing/adding members preserves `ClearRemindersConfirmDialog` for newly added existing habits that carry reminders, and `EmptyHabitChainConfirmDialog` when removing the last member of a saved chain.
   - **Transaction boundary vs Android scheduler side effects:**
     - Expose `suspend fun <R> runInTransaction(block: suspend () -> R): R` on `HabitChainRepository` (implemented via `database.withTransaction` in `HabitChainRepositoryImpl`), matching `TaskRepository.runInTransaction`.
     - Inside `CreateOrUpdateHabitChainUseCase`:
       1. Validate title, description, chain size, and `QUIT`-habit invariant **before** any DB write or alarm cancel.
       2. Inside a single `habitChainRepository.runInTransaction`: insert any `draftHabits` (forced `BUILD`, `reminderDate = null`, `repeatDays = null`, `colorKey = params.colorKey`), resolve final ordered `habitIds`, clear individual reminders for existing habits, sync `colorKey` for all members, and insert/update the `HabitChain`.
       3. **Outside** the Room transaction: cancel old habit reminders, cancel the old chain reminder (if editing), and schedule the new chain reminder if `periodicReminder != null`. This keeps DB rollback atomic and prevents holding write locks during `AlarmManager` IPC.

4. **Exiting pane freeze and back-handler ordering:**
   - Mirror `TaskBottomSheetContent`: keep `lastChainHabitEditor` frozen while `EditorSlideContainer` animates `1f -> 0f`, and format chain vs habit reminders independently.
   - Handler registration order inside `TempoModalBottomSheet`: outer `TempoModalSheetPredictiveBackHandler`, middle `EditorSlideContainer` `PredictiveBackHandler` (enabled only when `enteredFromChain == true`), innermost `TaskEditorBackHandler` (or shared focus-first back handler) so IME dismisses before peeking back to the chain.

5. **`HabitChainCard` connected-group layout (C2):**
   - Delete `AddHabitRow` and `onAddHabit` from `HabitChainCard`.
   - Replace `Column` default spacing with `Arrangement.spacedBy(ConnectedCardGap)` and bottom padding matching card chrome (`padding(top = 4.dp, start = 4.dp, end = 4.dp, bottom = 4.dp)`), passing `cardShape = CardGroupPosition.of(index, chainHabits.size).animatedShape(24.dp)` to each `HabitItem` so single-habit chains keep rounded corners on all sides.

6. **Collapsible `+ Add` picker (Option 2):**
   - `HabitChainMembersSection` maintains local `isAddPickerExpanded` state (collapsed whenever `availableBuildHabits` becomes empty or when sliding out to create a new habit).
   - If `availableBuildHabits.isNotEmpty()`, tapping `+ Add` toggles an `AnimatedVisibility` tonal card below the header containing `FlowRow` quick-add chips for available `BUILD` habits + a full-width `+ Create new habit` button.
   - If `availableBuildHabits.isEmpty()`, tapping `+ Add` slides straight to the new habit form.
   - Selecting an existing habit chip with `reminderDate != null` routes through the existing `ClearRemindersConfirmDialog` flow rather than silently stripping the user's reminder.

## Risks / Trade-offs

- **Risk:** `ClearRemindersConfirmDialog` previously ran at chain save time (`createOrUpdateHabitChain`). When adding an existing habit with a reminder to a saved chain that autosaves, triggering the dialog on chip tap ensures the user sees the confirmation immediately rather than during background autosave.
  - **Mitigation:** Intercept chip taps for habits with `reminderDate != null` and open `ClearRemindersConfirmDialog` with the pending addition; confirmed taps append the habit and clear its reminder.
- **Risk:** `RoutinesViewModelActions.kt` is already 1,179 lines.
  - **Mitigation:** Place new chain-slide and draft-habit helpers in dedicated files (`RoutinesViewModelChainActions.kt` and `RoutinesViewModelDraftHabitActions.kt`), keeping detekt baseline unchanged (<= 155).
- **Risk:** Extracting `EditorSlideContainer` could affect Tasks tests or screenshots if spacing/tags change.
  - **Mitigation:** Preserve exact dimensions, easing, test tag defaults, and run `:app:validateDebugScreenshotTest` and `:app:testDebugUnitTest` after extraction.
- **Risk:** `HabitChainCard` removing `AddHabitRow` changes `CompactHabitCardsTest` and `HabitBottomSheetTest`.
  - **Mitigation:** Update both instrumented tests and add `HabitChainSheetTest` covering empty state, Option 2 collapsible picker, Option 2A row controls, and Option B back header.
