# Design

## Context

In `TasksContent`, a single `LazyListState` (`rememberLazyListState()`) backs the `LazyColumn` for
every category. Meanwhile, `TasksViewModel.selectCategory()` (also called by `showDefaultCategory()`
when tapping the open Tasks tab) updates `selectedCategoryId` and `sortOption` synchronously on the
main thread, while `loadData()` recomputes `activeTasks`, `completedTaskGroups`, and `sectionedList`
asynchronously on `defaultDispatcher`.

Because both categories share the same `LazyListState` and emit identical static keys for structural
rows (`"active_header_*"`, `"completed_separator"`, `"group_header_*"`, `"completed_clear"`,
`"section_add"`), switching from a category to the default category and back exhibits multiple
scroll glitches:

- Carrying over the previous category's scroll index/offset (including across an empty favorite
  category, where `LazyColumn` unmounts while `listState` survives).
- Chasing `LazyListState`'s `lastKnownFirstItemKey` to an arbitrary index in the new category
  whenever both categories share a header or separator key.
- A one-frame race where resetting scroll on `selectedCategoryId` alone runs while the old
  category's items are still rendered, leaving the fresh `LazyListState` anchored to an old key
  right before the new category's items arrive.

## Decisions

- **Track the rendered list's category atomically via `listCategoryId`.**
  Add `val listCategoryId: Long = selectedCategoryId` to `TasksContract.UiState`.
  - Defaulting to `selectedCategoryId` keeps all existing `TasksContract.UiState(...)` constructors
    in previews and UI tests working without boilerplate.
  - Calling `copy(selectedCategoryId = newId)` in `selectCategory()` or `deleteCategory()`
    preserves the previous `listCategoryId` while the old category's items are still in `UiState`,
    keeping chip selection instant and existing synchronous `TasksViewModelTest` assertions intact.
  - `loadData().collect` writes `listCategoryId = data.effectiveSelectedId` in the same
    `mutableUiState.update` call as `activeTasks`, `completedTaskGroups`, and `sectionedList`, so
    the UI observes the new category identity and its items in one atomic frame.

- **Use a category-tagged `rememberSaveable` for `LazyListState`.**
  Introduce a small composable helper `rememberCategoryListState(categoryId: Long)` backed by
  `rememberSaveable(categoryId, saver = ...)`:
  - When `categoryId` changes (any category switch: Tasks tab reselect, chip tap, deletion
    fallback, undo restore), `rememberSaveable`'s input changes after initial restoration has been
    consumed, so it constructs a fresh `LazyListState(0, 0)`.
  - On configuration changes or tab round-trips (`SaveableStateHolder` in `NavDisplay`) where the
    user returns on the *same* category, the saver verifies `savedCategoryId == categoryId` and
    restores `(firstVisibleItemIndex, firstVisibleItemScrollOffset)`.
  - If the user leaves Tasks on category A and returns on category B (for example via a task
    notification), the saved category ID does not match B, so B starts cleanly at `(0, 0)`.

- **Scope `LazyColumn` and list-bound ephemeral state to `uiState.listCategoryId`.**
  - Wrap the `LazyColumn` (and `rememberViewportHold`) in `key(uiState.listCategoryId)` so
    switching categories disposes the old list's `LazyLayoutItemAnimator` state, sticky-header
    state, and any unspent `ViewportHold` snapshot instead of animating or restoring across
    categories.
  - Key `TaskDragState` and `SectionDragState` on `uiState.listCategoryId` so drag state stays
    aligned with the displayed list.
  - Update `TasksSectionShortcuts` to remember its `derivedStateOf` with `(shortcuts, listState)`
    and resolve the category using `uiState.listCategoryId`.

- **Adaptability across window size classes.**
  No size-class-specific constants or layout branches are added. Compact (bottom bar), Medium and
  Expanded (icon rail), Large and Extra-large (labeled rail, docked editor, section shortcuts), and
  Short windows (sticky section headers) all share the same `listCategoryId`-scoped list lifecycle.

## Risks / Trade-offs

- **Remounting `LazyColumn` on category switch** lays out the visible viewport from scratch instead
  of reusing item slots across categories. For a single screen of task cards this cost is negligible
  and avoids cross-category `animateItem()` swoops and stale anchor keys.
- **Transient sort mismatch during the single async frame** between `selectCategory()` and
  `loadData()`: `uiState.sortOption` already holds the target category's sort while `activeTasks`
  still holds the previous category's groups. `resolveActiveGroupLabel` / `resolveGroupLabel`
  already return `null` safely for unmatched keys, and `listCategoryId` ensures the incoming
  category's `LazyColumn` only mounts once its matching tasks and groups arrive.
