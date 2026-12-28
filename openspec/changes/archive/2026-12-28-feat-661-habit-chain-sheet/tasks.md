# Tasks

## 1. Shared Slide & Option B Header Extraction

- [x] 1.1 Extract `EditorSlideContainer`, `EditorSlideBackHeader`, and predictive-back peeking from `TaskBottomSheetSubtaskSlide.kt` into `app/src/main/java/com/mandrecode/tempo/core/ui/editor/EditorSlideContainer.kt` (parameterizing `backButtonTestTag`), update `TaskBottomSheetContent.kt` to call it, and remove `TaskBottomSheetSubtaskSlide.kt`. Verify `./gradlew :app:testDebugUnitTest :app:validateDebugScreenshotTest` passes with zero regressions.

## 2. Domain & Data Layer (`DraftHabit` + Transaction Boundary)

- [x] 2.1 Add pure-Kotlin `DraftHabit` model under `features/routines/domain/model/DraftHabit.kt` (zero `android.*`/Room/Compose imports) and add `suspend fun <R> runInTransaction(block: suspend () -> R): R` to `HabitChainRepository` and `HabitChainRepositoryImpl` using `database.withTransaction`. Verify compilation with `./gradlew :app:compileDebugKotlin`.
- [x] 2.2 Extend `CreateOrUpdateHabitChainUseCase` to accept ordered `ChainMember` entries (existing habit IDs interleaved with `DraftHabit` entries), validate title/description/size/`QUIT` invariant up front, insert draft habits + clear existing reminders + sync `colorKey` + persist the chain inside a single `habitChainRepository.runInTransaction`, and cancel/schedule `HabitReminderScheduler` alarms outside the transaction. Add unit tests covering atomic interleaving, rollback on validation failure, reminder clearing, and idempotency in `CreateOrUpdateHabitChainUseCaseTest.kt`. Verify with `./gradlew :app:testDebugUnitTest`.

## 3. Presentation State & ViewModel Actions

- [x] 3.1 Extend `RoutinesContract` with `ChainMemberRef` (`Existing`, `Draft`), `HabitDraftItem`, `ChainHabitEditorState`, stashed chain draft fields, and slide/draft/unlink `UiEvent`s (including `OpenChainHabitEditor`, `OpenDraftHabitEditor`, `OpenNewChainHabitEditor`, `ReturnToParentChain`, `SaveChainHabit`, `AddExistingHabitToChain`, `RemoveChainMember`, `ReorderChainMembers`, `DeleteDraftHabit`). Verify compilation with `./gradlew :app:compileDebugKotlin`.
- [x] 3.2 Add `RoutinesViewModelChainActions.kt` and `RoutinesViewModelDraftHabitActions.kt` (keeping `RoutinesViewModelActions.kt` lean for detekt) handling direct-entry chain loading (`enteredFromChain = false`), in-sheet slide entry (`enteredFromChain = true`), parent draft stashing/flushing, `ClearRemindersConfirmDialog` on adding an existing habit with a reminder, `EmptyHabitChainConfirmDialog` on removing the last member of a saved chain, interleaved draft/existing reordering, and delete routing (slide back vs close). Add unit tests in `RoutinesViewModelChainSheetTest.kt` and verify with `./gradlew :app:testDebugUnitTest`.

## 4. HabitChainCard & HabitChain Bottom Sheet UI

- [x] 4.1 Remove `AddHabitRow` and `onAddHabit` from `HabitChainCard` (and callers in `RoutinesContent.kt` and `HabitCardsPreviews.kt`) and convert its habit rows to connected groups using `CardGroupPosition.of(index, chainHabits.size).animatedShape(24.dp)` and `ConnectedCardGap` (C2). Update `CompactHabitCardsTest.kt` to assert no `"Add habit"` row and verify compilation with `./gradlew :app:compileDebugAndroidTestKotlin`.
- [x] 4.2 Add localized strings in both `app/src/main/res/values/strings.xml` and `app/src/main/res/values-es/strings.xml` (habits section header, `+ Add`, `+ Create new habit`, inline picker title, eyebrow labels `Habit in` / `New habit in` / `Draft in`, `Draft` badge, unlink description). Verify with `./gradlew :app:lintDebug`.
- [x] 4.3 Implement full-width `HabitChainMembersSection` (above Reminder and History) in `HabitBottomSheetChainComponents.kt` with `EditorPropertyRow`-aligned header (`Habits [X/Y]` + shape-reactive `+ Add`), collapsible inline tonal picker (Option 2: available `BUILD` habit chips + `+ Create new habit` CTA, or direct slide when none available), and Option 2A connected-group rows (drag handle only when `size > 1`, leading checkbox or color dot, title + optional `Draft` badge, trailing `×` unlink). Add `@Preview` functions under `src/debug/`.
- [x] 4.4 Wire `EditorSlideContainer` and `EditorSlideBackHeader` (Option B) into `HabitBottomSheetContent.kt`, freezing exiting `displayChainHabitEditor`, separating chain/habit formatted reminders, registering `TaskEditorBackHandler` innermost for keyboard-first Back dismissal, and connecting `HabitEditor` in `RoutinesScreen.kt`. Add `HabitChainSheetTest.kt` and update `HabitBottomSheetTest.kt` for empty state, Option 2 picker, Option 2A rows, direct slide, and Option B header; verify with `./gradlew :app:compileDebugAndroidTestKotlin`.

## 5. Final Verification

- [x] 5.1 Run `openspec validate feat-661-habit-chain-sheet`, `./gradlew ktlintFormat`, and `./gradlew :app:ktlintCheck :app:detekt :app:lintDebug :app:testDebugUnitTest :app:koverVerifyDebug :app:validateDebugScreenshotTest :app:compileDebugAndroidTestKotlin`; confirm `app/detekt-baseline.xml` has zero diff.

## Workflow follow-up

- Archive the change (`openspec-archive-change`) after implementation and review are complete, in the same PR before its final CI run.
- Verify the archived specs with `openspec validate --specs`.
