# Tasks

## 1. Implementation

- [x] 1.1 Add `listCategoryId: Long = selectedCategoryId` to `TasksContract.UiState` and update it
  atomically alongside `activeTasks`, `completedTaskGroups`, and `sectionedList` in
  `TasksViewModelDataLoading.kt` (`loadData()`).
- [x] 1.2 In `TasksContent.kt`, replace the shared `rememberLazyListState()` with a category-tagged
  `rememberCategoryListState(uiState.listCategoryId)` using `rememberSaveable`, and scope
  `LazyColumn`, `rememberViewportHold`, `TaskDragState`, and `SectionDragState` to
  `uiState.listCategoryId`.
- [x] 1.3 In `TasksContentSectionShortcuts.kt` and `TasksContent.kt`, include `listState` in the
  scroll-spy `remember(shortcuts, listState)` and resolve the category from `uiState.listCategoryId`.
- [x] 1.4 Add unit tests in `TasksViewModelTest.kt` verifying `listCategoryId` stays on the previous
  category until `loadData()` emits the newly selected category's tasks, then updates atomically
  (including `ShowDefaultCategory` and `CategorySelected`).
- [x] 1.5 Add Compose instrumented tests covering:
  - scrolling down in a non-default category, switching to the default category, and returning to
    the previous category starts both at the top;
  - switching between categories that share structural keys (`active_header_*` / `completed_separator`)
    starts at the top instead of chasing the shared key;
  - two-phase state transition (`selectedCategoryId` updates before `listCategoryId` + tasks) still
    starts the incoming category at the top;
  - switching through an empty default category and back starts at the top;
  - existing `TasksViewportHoldTest` (in-category completion hold) still passes.

## 2. Verification

- [x] 2.1 Validate OpenSpec artifact structure manually (`openspec` CLI is not installed in this Windows environment).
- [x] 2.2 Run `./gradlew ktlintFormat`, `./gradlew ktlintCheck`, `./gradlew :app:detekt`,
  `./gradlew testDebugUnitTest`, `./gradlew koverVerifyDebug`, and
  `./gradlew validateDebugScreenshotTest`.
- [x] 2.3 Run the Tasks instrumented tests (`TasksCategoryScrollTest`, `TasksViewportHoldTest`,
  `TasksContentTest`, `TasksSectionedContentTest`) on the Pixel 10 AVD via
  `./gradlew :app:connectedDebugAndroidTest` (32/32 passed).
- [x] 2.4 Update task checklist, sync `task-list-category-scroll` to `openspec/specs/`, and archive the OpenSpec change.
