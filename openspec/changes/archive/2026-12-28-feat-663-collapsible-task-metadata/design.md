# Design

## Context

See `proposal.md` for motivation and scope. Today `TaskBottomSheetFormSections.kt` renders a top-level task's `Category`, `Section` (conditional), `Priority`, `Reminder`, `Periodicity` (with sub-options when active), and `Attachments` directly as stacked `EditorPropertyRow` entries above `TaskBottomSheetSubtasksSection`. `TasksScreen` and `FocusTaskEditor` share `TaskEditor` (`TasksScreen.kt`), each with its own `TasksViewModel` instance backed by `TasksScreenPreferencesRepository`.

Visual exploration converged on **V2-D** with the **"Organize" / "Organización"** label (natural fit for scheduling, category, section, priority, and attachments, while avoiding collision with the description placeholder `"Add details"` / `"Añadir detalles"`): a borderless soft tonal tray (no outer border and no hairline divider), `10dp` squircles for active collapsed indicators, `2dp`-connected mini-squircles for dependent pairs (`Category` + `Section`, `Reminder` + `Periodicity`), a shape-and-color-reactive `36dp` toggle button, a text-free compact collapsed bar inside the tray, and an external flush-left `"Organize"` header when expanded aligned 1:1 with the icon-less `"Subtasks"` header (Option A) at `4.dp`.

## Goals / Non-Goals

**Goals:**
- Reduce vertical space above subtasks on demand without losing at-a-glance readability of task metadata.
- Match Tempo's existing Material 3 Expressive visual language (squarer = marked, `2dp`-connected paired buttons, press-state corner compression, semantic colors matching `TaskCardMetadata.kt`).
- Keep state persistence simple, device-local, and consistent across Tasks and Focus editors.
- Maintain clean single-row fit at `360dp` in both English and Spanish, plus hover/tooltip/keyboard support on larger windows.

**Non-Goals:**
- Modifying domain models, Room schema, reminder scheduling, recurrence rules, or backup format.
- Adding a `"Read-only"` badge/label to the `"Organize"` header for completed tasks.
- Collapsing metadata inside the subtask editor pane.

## Decisions

### 1. Visual tokens & layout ("V2-D · Organize")
- **Tray container colors (`isDockedPane` × `LocalIsDarkTheme.current`):**
  - Modal sheet Light: `MaterialTheme.colorScheme.surfaceContainer` (`#F4FBF8`, soft lift against `#EFF5F2` sheet).
  - Modal sheet Dark: `MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)` (gentle upward lift over `#161D1C` sheet, avoiding the sunken `#090F0E` pit of `surfaceContainerLowest`).
  - Docked pane Light: `MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)`.
  - Docked pane Dark: `MaterialTheme.colorScheme.surfaceContainerHigh` (`#161D1C`).
  - Animated corner radius: `26.dp` (collapsed) ↔ `22.dp` (expanded), `border = null`.
- **External expanded header:** Visible only while expanded (`AnimatedVisibility` widened by `Modifier.bleedHorizontally(6.dp)` so the press/hover ripple is never clipped horizontally by `expandVertically`). Full-width clickable row (`minHeight = 48.dp`, `padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)`, `Spacer(4.dp)` below so the pressed halo stays clearly above the tray, `clip(RoundedCornerShape(17.dp))` — concentric with the `11.dp`-radius `36.dp` toggle plus `6.dp` padding, `Role.Button`, `stateDescription` set to expanded). Left: `"Organize"` (`MaterialTheme.typography.titleSmall`, `FontWeight.SemiBold`, `MaterialTheme.colorScheme.onSurface`), visually aligned 1:1 with `"Subtasks"` at `4.dp`. Right: `36.dp` toggle button flush with the sheet's `end = 0.dp` content edge, matching `+ Add` height.
- **Text-free collapsed row:** Inside the tonal tray, full-width clickable row (`minHeight = 52.dp`, horizontal padding `12.dp`, vertical padding `8.dp`, `clip(RoundedCornerShape(containerRadius))`, `Role.Button`, `stateDescription` set to collapsed) containing only `TaskMetadataSummaryRow` (no text) and the trailing `36.dp` toggle button.
- **Shape-and-color-reactive toggle button (`36.dp`):** Visual state (`restingRadius`, `backgroundColor`, `contentColor`, `chevronRotation`) is hoisted at the top of `TaskMetadataCollapsibleSection` so both the collapsed and expanded toggles stay continuously synchronized during transitions. Resting radius morphs `18.dp` (collapsed circle) ↔ `11.dp` (expanded squircle), compressing to `8.dp` while pressed; colors animate `primaryContainer` / `onPrimaryContainer` (collapsed) ↔ `surfaceContainerHighest` / `onSurfaceVariant` (expanded); chevron rotates `0f` ↔ `180f`.
- **Coordinated motion:** All parts share the same non-bouncy spring (`Spring.DampingRatioNoBouncy`, `Spring.StiffnessMediumLow`): external header `expandVertically(expandFrom = Alignment.Bottom)` / `shrinkVertically(shrinkTowards = Alignment.Bottom)` + delayed fade, tray `AnimatedContent` with `SizeTransform(clip = true)`, container corner radius morph, and hoisted chevron rotation.
- **Collapsed indicator slots:**
  - Fixed order: `Category` (+ connected `Section`), `Priority`, `Reminder` (+ connected `Periodicity`), `Attachments`.
  - Height `32.dp`; single active squircle uses `RoundedCornerShape(10.dp)`.
  - Connected dependent pairs use `2.dp` horizontal gap with outer `10.dp` / inner `4.dp` corners (mirroring `ConnectedSelectorButton`).
  - Category color resolves via `resolveColor(category.color, colorScheme, isDarkTheme)`; when null (e.g. default Inbox), falls back to `secondaryContainer` / `onSecondaryContainer`.
  - Priority uses `priority.color` on `priority.containerColor`; Reminder (+ Periodicity) uses `onTertiaryContainer` on `tertiaryContainer`; Attachments uses `onSecondaryContainer` on `secondaryContainer` with numeric count.
  - Unset base slots render as bare icons tinted `onSurfaceVariant.copy(alpha = 0.35f)` with no background container.
- **Internal expanded padding:** `12.dp` horizontal and vertical padding inside the tray. Icon gutter width (`36.dp`) keeps the 3 priority buttons and scrollable chip rows comfortable at `360dp` in both English and Spanish.
- **Tooltips & pointer support:** Wrap each collapsed indicator slot with Material 3 `TooltipBox` (`PlainTooltip`) so hovering with a mouse/trackpad or long-pressing displays its exact state (`Category: Work · Section: Sprint 14`, `Priority: High`, `Reminder: ... · Repeat`, `2 attachments`, or unset text). Ensure the tooltip wrapper does not swallow normal taps that toggle the header row.

*Alternatives considered:*
- Bordered card (`1dp` `outlineVariant`) with a header divider (original Variant 2) was rejected because Tempo cards are borderless and separate hierarchy via tonal surfaces only.
- `surfaceContainerLowest` on modal sheet looked like a sunken `#090F0E` pit in Dark mode and a stark `#FFFFFF` box in Light mode; replaced with soft tonal tray fills.
- `"Details"` / `"Detalles"` collided with the description placeholder `R.string.add_details` (`"Add details"` / `"Añadir detalles"`) directly above it, and `"Properties"` / `"Propiedades"` felt slightly too technical; replaced with `"Organize"` / `"Organización"`.
- Text-free inline toggle on Category row (V2-A) reduced horizontal room for Category chips; V2-D keeps full-width Category chips and 1:1 sibling header symmetry with `"Subtasks"`.

### 2. Preferences, ViewModel sync & invariants
- **Preference API:** Add `isTaskSheetMetadataExpanded(): Boolean` (default `true`) and `setTaskSheetMetadataExpanded(expanded: Boolean)` to `TasksScreenPreferencesRepository` and `TasksScreenPreferencesRepositoryImpl` under `KEY_TASK_SHEET_METADATA_EXPANDED = "task_sheet_metadata_expanded"`. Device-local only (never included in backups).
- **Contract & ViewModel:**
  - Add `val isTaskSheetMetadataExpanded: Boolean = true` to `TasksContract.UiState`.
  - Add `data class SetTaskSheetMetadataExpanded(val expanded: Boolean) : UiEvent` to `TasksContract.UiEvent` (idempotent setter rather than blind toggle).
  - Initialize `UiState.isTaskSheetMetadataExpanded` from `tasksScreenPreferencesRepository.isTaskSheetMetadataExpanded()`.
  - Refresh `isTaskSheetMetadataExpanded` from the repository inside `showTaskDialog(...)` so separate `TasksViewModel` instances (`TasksScreen` and `FocusTaskEditor`) always pick up the latest preference toggled in the other host.
- **UI plumbing:** Add optional defaulted parameters to `TaskBottomSheet`, `TaskBottomSheetContent`, `TaskBottomSheetBodyState`, and `TaskBottomSheetBodyActions`:
  - `isMetadataExpanded: Boolean = true`
  - `onSetMetadataExpanded: (Boolean) -> Unit = {}`
  Keeping defaults keeps existing callers, previews, and tests backward-compatible.
- **Attachment-error auto-expand invariant:** Keep a local `var errorExpandedOverride by rememberSaveable(editorKey) { mutableStateOf(false) }` inside `TaskBottomSheetContent` / `TaskMetadataCollapsibleSection`. When `attachmentErrors.isNotEmpty()` while collapsed, set `errorExpandedOverride = true` so the section displays immediately **without overwriting** the persisted collapsed preference. When the user manually collapses/expands the header, clear `errorExpandedOverride` and persist the user's explicit choice via `onSetMetadataExpanded(...)`.
- **Boundary note:** This change touches zero persistence transactions, reminder alarms, or recurrence scheduling side effects; it only persists a UI preference in `SharedPreferences`.

### 3. Unified Subtasks header (Option A)
- Refactor `TaskBottomSheetSubtasksSection.kt` to remove `EmptySubtasksRow` and the `EditorPropertyRow` / `ic_subtasks` icon gutter from `SubtasksSectionHeader`.
- Render one shared flush-left header row (`padding(start = 4.dp)` matching `"Organize"` alignment):
  - Left: `"Subtasks"` (`titleSmall`, `FontWeight.SemiBold`, `onSurface`) + `AnimatedVisibility` completion count badge (`completed/total`) when `totalCount > 0`.
  - Right: `SubtasksHeaderAddButton` (`+ Add`, disabled when `isParentCompleted`).
- Preserve existing test tags (`TASK_SHEET_SUBTASKS_SECTION_TEST_TAG`, `TASK_SHEET_ADD_SUBTASK_BUTTON_TEST_TAG`, `TASK_SHEET_SUBTASK_COUNT_BADGE_TEST_TAG`).

### 4. Localization
- Add matching entries in `app/src/main/res/values/strings.xml` and `app/src/main/res/values-es/strings.xml`:
  - `task_organize_section_title` (`"Organize"` / `"Organización"`)
  - `expand_task_organize` (`"Show organize options"` / `"Mostrar organización"`)
  - `collapse_task_organize` (`"Hide organize options"` / `"Ocultar organización"`)
  - `task_organize_state_expanded` (`"Expanded"` / `"Expandido"`)
  - `task_organize_state_collapsed` (`"Collapsed"` / `"Colapsado"`)
  - Tooltip / accessibility strings for unset and composed summary states (reusing `category_label`, `section_label`, `priority_label`, `reminder_label`, `attachments`, `subtasks_section_title`, `add_subtask_short` where already defined).

## Risks / Trade-offs

- **Narrow `360dp` horizontal budget inside expanded card** → Container padding + icon column inside `"Organize"` reduces inner width relative to bare `EditorPropertyRow`. Mitigation: tune inner horizontal padding (`12.dp`) and icon column width (`36.dp`–`40.dp`), and verify both collapsed and expanded states at `360dp` in English and Spanish instrumented tests.
- **`TooltipBox` intercepting row click on collapsed indicators** → Placing interactive tooltip anchors inside a clickable header row can interfere with single-tap propagation if misconfigured. Mitigation: keep `TooltipBox` non-focusable/non-consuming for clicks (or rely on `pointerInput` hover / `enableUserInput = true` tested directly with Compose UI tests asserting tapping an indicator toggles the header).
- **Separate `TasksViewModel` instances in Tasks and Focus** → If preference is read only in `init`, toggling in Tasks wouldn't reflect in an already-created `FocusTaskEditor` ViewModel (and vice versa). Mitigation: re-read `tasksScreenPreferencesRepository.isTaskSheetMetadataExpanded()` inside `showTaskDialog(...)`.
- **Screenshot test baseline shift** → `AdaptiveSheetScreenshots` renders `TaskBottomSheet` docked on tablet widths, so both reference images will change visually. Mitigation: run `./gradlew updateDebugScreenshotTest`, inspect `app/build/reports/screenshotTest/preview/debug/index.html`, and verify with `./gradlew validateDebugScreenshotTest`.
