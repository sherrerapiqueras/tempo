# Tasks

## 1. Preferences & ViewModel State

- [x] 1.1 Add `isTaskSheetMetadataExpanded(): Boolean` (default `true`) and `setTaskSheetMetadataExpanded(expanded: Boolean)` to `TasksScreenPreferencesRepository` and `TasksScreenPreferencesRepositoryImpl` (`KEY_TASK_SHEET_METADATA_EXPANDED`), and verify with new unit tests in `TasksScreenPreferencesRepositoryTest`.
- [x] 1.2 Add `isTaskSheetMetadataExpanded: Boolean = true` to `TasksContract.UiState`, add `SetTaskSheetMetadataExpanded(val expanded: Boolean)` to `TasksContract.UiEvent`, initialize and refresh the flag from `tasksScreenPreferencesRepository` inside `TasksViewModel` and `showTaskDialog(...)`, and verify persistence + cross-host refresh with unit tests in `TasksViewModelTest`.

## 2. Localization

- [x] 2.1 Add matching English and Spanish string resources for `"Organize"` / `"Organización"`, `"Show organize options"` / `"Mostrar organización"`, `"Hide organize options"` / `"Ocultar organización"`, state descriptions, and collapsed indicator tooltip/accessibility descriptions in `app/src/main/res/values/strings.xml` and `app/src/main/res/values-es/strings.xml`, and verify zero translation lint errors via `./gradlew lintDebug`.

## 3. Collapsible Metadata Component & Sheet Integration

- [x] 3.1 Create `app/src/main/java/com/mandrecode/tempo/features/tasks/presentation/components/TaskMetadataCollapsibleSection.kt` implementing the V2-D soft tonal tray (`surfaceContainer` Light modal / `onSurface @ 4%` Dark modal & Light docked / `surfaceContainerHigh` Dark docked, `26.dp` collapsed ↔ `22.dp` expanded), text-free clickable collapsed row (`minHeight = 52.dp`) with single-row semantic squircle summary (4 base slots + `2.dp`-connected `Section` and `Periodicity` mini-squircles + attachment count + muted unset icons), external flush-left clickable `"Organize"` header when expanded (visually at `start = 4.dp`, aligned 1:1 with `"Subtasks"`, symmetric `6.dp` concentric ripple halo via `bleedHorizontally(6.dp)` and `17.dp` clip radius, `4.dp` gap above tray), hoisted `36.dp` shape-and-color-reactive toggle button (`primaryContainer` circle ↔ `surfaceContainerHighest` squircle, press compression, `180°` chevron rotation), coordinated non-bouncy spring transitions (`AnimatedVisibility` header + `AnimatedContent`/`SizeTransform` tray), `TooltipBox` hover/long-press tooltips, and local auto-expand override when `attachmentErrors` becomes non-empty (without overwriting the saved preference). Verify with `src/debug/` Light/Dark `@Preview` composables covering empty, partial, full (with section, periodicity, attachments), completed, expanded, and collapsed states.
- [x] 3.2 Thread optional defaulted `isMetadataExpanded: Boolean = true` and `onSetMetadataExpanded: (Boolean) -> Unit = {}` through `TaskBottomSheet.kt`, `TaskBottomSheetContent.kt`, `TaskBottomSheetModels.kt`, `TaskBottomSheetFormSections.kt`, and `TasksScreen.kt` (`TaskEditor`, shared with `FocusTaskEditor`), keeping top-level creation/editing wrapped in `TaskMetadataCollapsibleSection` and leaving the subtask editor pane unwrapped. Ensure expanded internal controls fit cleanly at `360dp` in both English and Spanish, and verify compilation with `./gradlew assembleDebug`.

## 4. Subtasks Header Refinement (Option A)

- [x] 4.1 Refactor `TaskBottomSheetSubtasksSection.kt` to remove `EmptySubtasksRow` and the leading `ic_subtasks` icon / `48dp` gutter, sharing one flush-left text-only `"Subtasks"` header across empty and populated states with the `completed/total` badge visible only when `totalCount > 0` and the tonal `"+ Add"` button on the right (keeping all existing test tags). Update `TaskBottomSheetSubtasksSectionPreviews.kt` and verify empty/populated/completed states in `TaskBottomSheetSubtasksTest`.

## 5. Instrumented UI Tests & Verification

- [x] 5.1 Add `TaskBottomSheetMetadataCollapseTest.kt` in `app/src/androidTest/` covering: default expanded state showing external `"Organize"` header, tapping the collapsed row and expanded header toggles state (verifying `"Organize"` is absent when collapsed), single-row `360dp` layout with all indicators populated, `Section`/`Periodicity` conditional indicators, muted unset slots, attachment count indicator, attachment-error local auto-expand without clobbering preference, completed task collapsing with no `"Read-only"` label, and subtask pane exclusion. Verify existing `TaskBottomSheetSectionTest`, `TaskBottomSheetTest`, `TaskBottomSheetSubtasksTest`, and `FocusTaskEditorTest` remain green on a Pixel 10 AVD (when available).
- [x] 5.2 Run `openspec validate feat-663-collapsible-task-metadata`, `./gradlew ktlintFormat && ./gradlew ktlintCheck && ./gradlew :app:detekt`, `./gradlew lintDebug`, and `./gradlew testDebugUnitTest`; resolve any reported issues until all pass.
- [x] 5.3 Run `./gradlew updateDebugScreenshotTest`, review the rendered diff report at `app/build/reports/screenshotTest/preview/debug/index.html` for `AdaptiveSheetScreenshots` (`DockedTasksScreenNewTask`, `DockedTasksScreenEditTask`), confirm intended layout changes, and verify `./gradlew validateDebugScreenshotTest` passes.

## Workflow follow-up

- Review the PR diff against `main` in a loop before merge and keep CI green.
- Archive `feat-663-collapsible-task-metadata` with `openspec-archive-change` in the same PR once implementation and required verification are complete.
