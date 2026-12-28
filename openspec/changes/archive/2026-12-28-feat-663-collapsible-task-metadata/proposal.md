# Proposal

Originating GitHub issue: #663 (follow-up to #633 / #662).

## Why

With subtasks now managed directly inside `TaskBottomSheet`, the 4–6 stacked metadata rows above Subtasks (`Category`, `Section`, `Priority`, `Reminder`, `Periodicity`, `Attachments`) consume substantial vertical space—especially on compact `360dp` screens or when the user primarily wants to work through subtasks. Grouping those rows into a collapsible tonal block gives subtasks more visual prominence while keeping task metadata legible at a glance and one tap away.

## What Changes

- **Collapsible metadata container for top-level tasks (V2-D):** Group `Category`, `Section`, `Priority`, `Reminder`, `Periodicity`, and `Attachments` inside a borderless soft tonal tray (`surfaceContainer` on Light modal sheet, `onSurface @ 4%` on Dark modal sheet and Light docked pane, `surfaceContainerHigh` on Dark docked pane) above Subtasks. When collapsed, show a compact text-free single row (`52dp` min height) inside the tray with semantic squircles and a trailing `36dp` toggle button. When expanded, reveal an external flush-left `"Organize"` / `"Organización"` header (`start = 4dp`, aligned 1:1 with `"Subtasks"`, `48dp` min height, full-row clickable with a symmetric `6dp` concentric ripple halo bleeding past the content margins) with the trailing `36dp` toggle above the `22dp`-radius tray. All expand/collapse transitions share a coordinated non-bouncy spring.
- **Single-row semantic squircle summary when collapsed:** Show a compact, non-wrapping summary row in a fixed order: the 4 base slots (`Category`, `Priority`, `Reminder`, `Attachments`) are always visible (active items in `10dp` semantic squircle fills matching task cards, unset items as bare muted icons), while conditional slots (`Section`, `Periodicity`) appear only when active as `2dp`-connected mini-squircles beside their parent (`Category`, `Reminder`). Attachments include their count when ≥ 1 file is attached.
- **Persisted global preference:** Store a single device-local expanded/collapsed boolean preference in `TasksScreenPreferencesRepository` (defaulting to **expanded** on first use), shared across task creation and editing and synchronized across both Tasks and Focus editors.
- **Refined sibling section headers & edge cases:**
  - Refine `TaskBottomSheetSubtasksSection` so empty and populated states share a flush-left text-only header (`"Subtasks"`, removing the leading `ic_subtasks` icon and `48dp` icon gutter) with the `completed/total` badge shown only when ≥ 1 subtask exists and the tonal `"+ Add"` button on the right.
  - Auto-expand the metadata container locally when `attachmentErrors` becomes non-empty so inline error feedback is never hidden.
  - Keep completed top-level tasks collapsible with no extra "Read-only" label or badge in the `"Organize"` header; internal Priority, Reminder, and Periodicity controls keep their existing disabled state.
- **Adaptive polish:** Keep the same collapsible block and preference across Compact (`360dp`), Medium, Expanded (side sheet `≥840dp`), and Large (`DockedPane` `≥1200dp`), adding pointer hover styling, keyboard focus indicators, descriptive hover tooltips on collapsed indicator slots, and accessibility semantics.

### Non-goals

- Do not collapse metadata inside the subtask editor pane (`isSubtaskPane = true` / `task.parentTaskId != null`).
- Do not add a "Read-only" label or badge to the `"Organize"` header on completed tasks.
- Do not back up or cloud-sync the metadata expansion preference (remains device-local in `SharedPreferences` alongside `show_completed_tasks` and `collapsed_section_ids`).
- Do not change Room schema, domain models, reminders, or backend contracts.

## Capabilities

### New Capabilities
- `task-sheet-collapsible-metadata`: Collapsible tonal metadata group ("Organize") above subtasks for top-level tasks in `TaskBottomSheet`, including its V2-D external expanded header and text-free collapsed single-row semantic squircle summary, shape-and-color-reactive toggle button, persisted global preference, attachment-error auto-expansion, completed-task behavior, and adaptive pointer/keyboard/tooltip support.

### Modified Capabilities
- `task-subtasks-sheet`: Update the subtasks section header requirement so both empty and populated states use a unified flush-left text-only header (`"Subtasks"`, without the leading `ic_subtasks` icon or `48dp` gutter), showing the completion count badge only when ≥ 1 subtask exists and the tonal `"+ Add"` button on the right.

## Impact

- **Preferences & state:** `core/data/preferences/TasksScreenPreferencesRepository.kt`, `TasksScreenPreferencesRepositoryImpl.kt`, `features/tasks/presentation/TasksContract.kt`, `TasksViewModel.kt`, `TasksViewModelTaskActions.kt`, `TasksScreen.kt` (shared by `FocusTaskEditor`).
- **UI components:** New `features/tasks/presentation/components/TaskMetadataCollapsibleSection.kt`; updates to `TaskBottomSheet.kt`, `TaskBottomSheetContent.kt`, `TaskBottomSheetModels.kt`, `TaskBottomSheetFormSections.kt`, and `TaskBottomSheetSubtasksSection.kt`.
- **Localization:** Matching English and Spanish entries in `app/src/main/res/values/strings.xml` and `app/src/main/res/values-es/strings.xml`.
- **Previews & tests:** `src/debug/` previews for the collapsible metadata block and subtasks header, `src/screenshotTest/` references (`AdaptiveSheetScreenshots`), unit tests (`TasksScreenPreferencesRepositoryTest`, `TasksViewModelTest`), and instrumented tests (`TaskBottomSheetMetadataCollapseTest`, `TaskBottomSheetSubtasksTest`).
