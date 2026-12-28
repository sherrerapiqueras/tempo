# Tasks

## 1. Domain & Data: Category Cascade and Atomic Parent + Draft Subtasks

- [x] 1.1 Add `TaskDao.updateCategoryForSubtasks(parentId: Long, categoryId: Long)` and cascade parent `categoryId` updates to direct subtasks inside a Room transaction in `TaskRepositoryImpl.updateTask` (without altering reminders or calling `TaskReminderScheduler` inside the transaction); verify with a repository/DAO unit test confirming direct subtasks move with the parent and reminders remain untouched.
- [x] 1.2 Add atomic creation support for a parent task plus draft subtasks (each inheriting the parent's `categoryId`, sequential `sortOrder`, and optional pending attachments) inside a single Room transaction, with `TaskReminderScheduler.schedule` invoked **outside** the transaction for the parent and each non-completed subtask with a reminder; verify with unit tests covering rollback on failure, attachment linking, and idempotent reminder scheduling.
- [x] 1.3 Remove silent unlinking (`shouldUnlink`) when updating a subtask in `TasksViewModelTaskActions.kt` so subtasks always keep their `parentTaskId` and parent category; verify with a unit test asserting updating a subtask never sets `parentTaskId = null`.

## 2. Presentation State & ViewModel (Slide Navigation, Drafts, Focus Cleanup)

- [x] 2.1 Extend `TasksContract.TaskFormState` with in-sheet navigation state (`activePane` / `SubtaskEditorState`, `enteredFromParent`, and `draftSubtasks: ImmutableList<SubtaskDraft>` with stable local `tempId` and pending attachments) using `kotlinx.collections.immutable` types; verify compilation with `./gradlew compileDebugKotlin`.
- [x] 2.2 Implement `TasksViewModel` events/actions for entering an existing or new subtask from the parent (flushing parent autosave first), returning to the parent via pill or Back (flushing subtask autosave or guarding unsaved new drafts), creating/editing/toggling/reordering/deleting draft subtasks in memory, cleaning up temp attachment copies when a new parent or draft is cancelled, and loading the parent task lazily when a subtask is opened directly from `TaskCard` or Focus; verify with `TasksViewModel` unit tests covering edit, draft CRUD, reorder, delete-subtask slide-back vs direct-entry close, and cancel cleanup.
- [x] 2.3 Remove `FocusContract.TaskEditorTarget.NewSubtask`, `FocusContract.UiEvent.AddSubtask`, and their handlers in `FocusViewModel.kt`, `FocusEditors.kt`, `FocusContent.kt`, and `PlanTaskRow.kt`; verify with `./gradlew testDebugUnitTest --tests "*Focus*"` and confirm no remaining references to `AddSubtask` or `TaskEditorTarget.NewSubtask`.

## 3. Unified `SubtaskItem` & `TaskItem` Cleanup

- [x] 3.1 Update `SubtaskItem` and `SubtaskMetadataRow` in `TaskCardMetadata.kt` to accept `groupPosition: CardGroupPosition = CardGroupPosition.SINGLE` and `reorderable: Boolean = false`, render connected-group corner radii, show `ic_attach_file` when `subtask.hasAttachments`, replace trailing `ic_edit` with `ic_chevron_right`, and show `ic_drag_handle` only when `reorderable` is `true`; verify with `src/debug/` previews covering Light/Dark, single vs multiple rows, attachments, and `reorderable` true/false.
- [x] 3.2 Remove the `ic_add_row_below` IconButton, `onAddSubtask`, and `showAddSubtaskAction` from `TaskItem` (`TaskCard.kt`) and update all call sites (`TasksContent.kt`, `FocusContent.kt`, `PlanTaskRow.kt`, `ImmersiveSessionView.kt`) to pass `groupPosition` and `reorderable` (`subtasks.size > 1` only in `TaskItem` where drag-to-reorder is wired; `false` in Focus Agenda, `PlanTaskRow`, and `ImmersiveSessionView`); verify with unit/UI tests confirming the add-subtask button is gone and drag handles appear only when reorderable with 2+ items.

## 4. `TaskBottomSheet` Subtasks Section, Horizontal Slide & Localization

- [x] 4.1 Add new string resources for subtasks section title, add action, back-to-parent content description, open-subtask content description, new-subtask label, draft badge, and delete-subtask label in both `app/src/main/res/values/strings.xml` and `app/src/main/res/values-es/strings.xml`; verify with `./gradlew lintDebug` (zero `MissingTranslation` / `ExtraTranslation` errors).
- [x] 4.2 Create `TaskBottomSheetSubtasksSection.kt` rendering (a) 0 subtasks as an `EditorPropertyRow` with subtasks icon and tonal `EditorAddButton` (disabled when parent is completed), and (b) ≥1 subtasks as the Option B full-width header (icon + title + `X/Y` badge + `+ Add` button, disabled when parent is completed) above connected-group `SubtaskItem` rows with long-press drag-to-reorder (`reorderable = subtasks.size > 1`); verify with `src/debug/` previews (Light/Dark, 0/1/3 subtasks, completed parent).
- [x] 4.3 Hide the Category row in `TaskBottomSheetFormSections.kt` for subtasks (matching Section, Periodicity, and Subtasks), place `TaskBottomSheetSubtasksSection` after Attachments and before the footer for top-level tasks, and implement the top `← [Parent title]` breadcrumb pill plus `AnimatedContent` horizontal slide inside `TaskBottomSheetContent.kt` while keeping `TempoModalBottomSheet` mounted across parent ↔ subtask transitions (working in Compact modal sheet, Medium/Expanded side sheet, and Large/Extra-large docked pane); verify with `src/debug/` previews and manual/UI checks of the slide transition.
- [x] 4.4 Wire the back-handler priority stack inside `TaskBottomSheetContent.kt` / `TaskEditorBackHandler.kt`: innermost IME-dismiss handler (`task-editor-keyboard-dismissal`), middle `PredictiveBackHandler` enabled only when `isInSubtask && enteredFromParent` (sliding back to parent), and outermost `TempoModalBottomSheet` full-sheet dismiss (scrim, swipe-down, `Escape`); also support `Alt+Left` on hardware keyboards when inside a subtask; verify with Compose UI tests covering IME-first Back, parent-return Back, direct-entry Back closing sheet, and scrim/Escape closing entire sheet.
- [x] 4.5 Add Compose UI tests covering `TaskBottomSheet` subtasks at `360.dp` constrained width (0-subtask row morphing to Option B header + connected group on adding first subtask, metadata icons including attachments, chevron trailing icon, disabled `+ Add` on completed parent, hidden Category on subtask, draft subtask creation); verify those tests pass via `./gradlew testDebugUnitTest` (or `connectedDebugAndroidTest` on the Pixel 10 AVD when instrumented).

## 5. Integration, Screenshot Review & Quality Gates

- [x] 5.1 Run `./gradlew ktlintFormat && ./gradlew :app:ktlintCheck && ./gradlew :app:detekt && ./gradlew lintDebug` and fix any formatting, lint, or detekt findings (without growing `app/detekt-baseline.xml`).
- [x] 5.2 Run `./gradlew testDebugUnitTest && ./gradlew koverVerifyDebug` and verify all tests pass and coverage meets thresholds (80% line, 70% branch).
- [x] 5.3 Run `./gradlew validateDebugScreenshotTest`; if `TaskItem` / `SubtaskItem` changes cause expected diffs, run `./gradlew updateDebugScreenshotTest`, inspect `app/build/reports/screenshotTest/preview/debug/index.html` to verify every moved pixel matches the spec, and re-run `./gradlew validateDebugScreenshotTest`.
- [x] 5.4 Run `openspec validate feat-633-subtasks-in-task-sheet` and verify zero validation issues.

## Workflow follow-up

- Run the agent self-review loop (`AGENTS.md` → Review Loop) against `main` once implementation is complete.
- Archive `feat-633-subtasks-in-task-sheet` with `openspec-archive-change` in the same PR before the final CI run.
- Open a PR titled `feat(#633): manage subtasks inside task bottom sheet` targeting `main` with `Closes #633`.
