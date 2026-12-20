# Tasks

## 1. Domain Plain-Text Share Formatter

- [x] 1.1 Create pure-Kotlin `TaskShareTextFormatter` in `app/src/main/java/com/mandrecode/tempo/features/tasks/domain/util/TaskShareTextFormatter.kt` (returning trimmed subject and formatted plain-text body with optional trimmed description and Markdown checklist subtasks `- [ ]` / `- [x]`, omitting metadata and attachments) and add unit tests in `TaskShareTextFormatterTest.kt` covering title-only, title + description, title + subtasks, title + description + subtasks, whitespace trimming, and blank subtask filtering; verify with `./gradlew testDebugUnitTest --tests "*TaskShareTextFormatterTest*"`.

## 2. Presentation Contract, ViewModel, and Android Share Dispatch

- [x] 2.1 Add `TasksContract.UiEvent.ShareTask(taskId, title, description)` and `TasksContract.UiEffect.ShareTask(subject, text)` in `TasksContract.kt`, handle `ShareTask` in `TasksViewModel` (resolving subtasks across all tasks in `uiState.tasks` ordered by `sortOrder` then `id`, ignoring blank titles, and emitting `UiEffect.ShareTask`), and add ViewModel unit tests in `TasksViewModelTest.kt` verifying live edited values, cross-category subtask lookup, subtask ordering, and blank-title guard; verify with `./gradlew testDebugUnitTest --tests "*TasksViewModelTest*"`.
- [x] 2.2 Handle `TasksContract.UiEffect.ShareTask` in `TasksEffects.kt` by launching `Intent.createChooser` for `Intent(Intent.ACTION_SEND)` (`text/plain`, `EXTRA_SUBJECT`, `EXTRA_TEXT`) inside a `try/catch (ActivityNotFoundException)` guard so Tasks, Focus, and Focus Session screens all share through the same effect handler; add unit tests for intent construction and verify with `./gradlew testDebugUnitTest`.

## 3. Resources and Task Editor UI

- [x] 3.1 Add Material Symbols Rounded filled `ic_share.xml` (`960x960` viewport, `android:tint="?android:attr/colorControlNormal"`) in `app/src/main/res/drawable/` and add localized `share_task` strings to both `app/src/main/res/values/strings.xml` (`Share task`) and `app/src/main/res/values-es/strings.xml` (`Compartir tarea`); verify with `./gradlew lintDebug` (zero `MissingTranslation`/`ExtraTranslation` issues).
- [x] 3.2 Add optional `onShare: ((title: String, description: String) -> Unit)? = null` to `TaskBottomSheet`, `TaskBottomSheetContent`, `TaskBottomSheetModels` (`TASK_BOTTOM_SHEET_SHARE_BUTTON_TEST_TAG`), and `TaskTitleSection` (trailing `IconButton` shown only in edit mode, disabled when `taskTitle.isBlank()`, flushing autosave on tap while keeping the sheet open), wire it in `TaskEditor` (`TasksScreen.kt`), and add UI tests in `TaskBottomSheetTest.kt` covering visibility (create vs edit, completed task, subtask), disabled-on-blank state, live-edit share callback, autosave flush, and keeping the sheet open; verify with `./gradlew assembleDebug assembleDebugAndroidTest`.
- [x] 3.3 Update `DockedTasksScreen` in `app/src/screenshotTest/java/com/mandrecode/tempo/screenshots/AdaptiveSheetScreenshots.kt` to pass `onShare` for `DockedTasksScreenEditTask`, run `./gradlew updateDebugScreenshotTest`, visually review the diff report at `app/build/reports/screenshotTest/preview/debug/index.html` to confirm title-row alignment and no regressions, and verify `./gradlew validateDebugScreenshotTest` passes.

## 4. Full Verification

- [x] 4.1 Run `./gradlew ktlintFormat`, `./gradlew ktlintCheck`, `./gradlew :app:detekt`, `./gradlew lintDebug`, `./gradlew testDebugUnitTest`, `./gradlew validateDebugScreenshotTest`, and `openspec validate feat-597-share-task-text --strict`; confirm every check is green.

## Workflow follow-up

- Run the agent review loop against the base branch and fix any real findings before archiving.
- Archive `feat-597-share-task-text` with `openspec-archive-change` once implementation and verification are complete, and include the archive in the PR.
