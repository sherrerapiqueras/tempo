# Proposal

## Why

Issue [#595](https://github.com/sherrerapiqueras/tempo/issues/595): tapping the open **Tasks** tab to
jump to the favorite (default) category and then returning to the previous category leaves the
vertical task list at a weird scroll position instead of at the top.

Three things in `TasksContent` and `TasksViewModel` cause this together:

1. **Single shared `LazyListState` across categories.** `TasksContent` holds one
   `rememberLazyListState()` for every category and never resets it when the category changes. If
   the favorite category is empty, `LazyColumn` unmounts while `listState` retains the previous
   category's scroll offset; if it is shorter or scrolled, the offset leaks back and forth.
2. **Shared static item keys across categories.** Non-task rows (`active_header_*`,
   `completed_separator`, `group_header_*`, `completed_clear`, `section_add`) reuse the same
   `LazyColumn` keys in every category. Compose's `LazyListState` anchors on `lastKnownFirstItemKey`,
   so if the top visible row in one category shares a key with a row lower down in the next
   category (for example `active_header_active_date_no_date` or `completed_separator`), the list
   silently jumps down to chase that key and `animateItem()` slides reused rows across the screen.
3. **Two-phase category switch in `TasksViewModel`.** `selectCategory()` updates
   `selectedCategoryId` immediately on the main thread, while `loadData()` filters and groups the
   new category's tasks asynchronously on `defaultDispatcher`. Resetting scroll solely when
   `selectedCategoryId` changes would run while the old category's items are still composed, letting
   the list anchor on an old key and still jump when the new category's tasks arrive one frame later.

## What Changes

- Add `listCategoryId: Long = selectedCategoryId` to `TasksContract.UiState` so the UI knows which
  category the currently emitted `activeTasks`, `completedTaskGroups`, and `sectionedList` belong
  to. `loadData()` updates `listCategoryId` atomically with those collections, while
  `selectCategory()` and `deleteCategory()` keep updating `selectedCategoryId` immediately for crisp
  chip feedback.
- Scope the vertical task list's `LazyListState`, `LazyColumn`, `rememberViewportHold`,
  `TaskDragState`, and `SectionDragState` to `uiState.listCategoryId`:
  - Switching categories always starts the new category's task list at index `0`, offset `0`, with
    no cross-category key chasing, no cross-category `animateItem()` glides, and no leaked
    viewport-hold restoration from the previous category.
  - Staying on the same category preserves scroll position across configuration changes, tab
    switches (e.g. Tasks → Routines → Tasks), and in-category task completion (`rememberViewportHold`).
  - Returning to Tasks on a *different* category than the one saved (e.g. from a notification)
    discards the stale saved scroll offset and starts at the top.
- Update `TasksSectionShortcuts` (shown on Large and Extra-large widths) to key its scroll-spy
  `derivedStateOf` on `listState` as well as `shortcuts` and read the category for
  `uiState.listCategoryId`, so shortcut selection and jumps stay bound to the active list.

### Adaptability

Behaviour is identical across all window size classes:

- **Compact (< 600 dp, portrait bottom bar):** Switching categories via Tasks tab reselect or chip
  tap starts the task list at the top.
- **Medium / Expanded (600–1199 dp, collapsed icon rail):** Identical.
- **Large / Extra-large (≥ 1200 dp, labeled rail + section shortcuts + docked editor):** Identical;
  section shortcuts rebind to the new category's `LazyListState` so the first section starts checked
  and shortcut taps scroll the new list.
- **Short windows (< 480 dp height, sticky section headers):** Identical; remounting the list per
  `listCategoryId` also clears sticky-header state from the previous category.

### Non-goals

- Changing `CategoryChipRow` horizontal chip scrolling.
- Remembering and restoring per-category vertical scroll positions across category switches.
- Changing `tab-reselect` behavior when already on the default category (tapping the open Tasks tab
  while already on the default category continues to do nothing).
- Changing in-category scroll behavior when completing tasks (`rememberViewportHold`).

## Capabilities

### New Capabilities

- `task-list-category-scroll`: vertical Tasks list scroll lifecycle across category switches,
  same-category updates, and tab round-trips.

## Impact

- `app/src/main/java/com/mandrecode/tempo/features/tasks/presentation/TasksContract.kt`
- `app/src/main/java/com/mandrecode/tempo/features/tasks/presentation/TasksViewModelDataLoading.kt`
- `app/src/main/java/com/mandrecode/tempo/features/tasks/presentation/TasksContent.kt`
- `app/src/main/java/com/mandrecode/tempo/features/tasks/presentation/TasksContentSectionShortcuts.kt`
- Unit tests in `app/src/test/java/com/mandrecode/tempo/features/tasks/presentation/TasksViewModelTest.kt`
- Instrumented Compose UI tests in `app/src/androidTest/java/com/mandrecode/tempo/features/tasks/presentation/`
