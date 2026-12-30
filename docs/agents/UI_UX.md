# UI_UX.md

## Architecture: MVI + UDF (Unidirectional Data Flow)

### Contract Pattern

Every screen has a `[Feature]Contract.kt` containing:

1. **`data class UiState`**: Immutable state representation
    - Must use `val` properties
    - Must use `kotlinx.collections.immutable` collections (ImmutableList, ImmutableMap)
    - Single source of truth for the UI
2. **`sealed interface UiEvent`**: User actions from the UI
    - Represents all possible user interactions
    - Examples: `OnTaskClicked`, `OnDeleteClicked`, `OnFilterChanged`
3. **`sealed interface UiEffect`**: One-time events
    - Navigation events
    - Toast/Snackbar messages
    - System interactions (vibration, etc.)

### ViewModel Rules

1. **State Management:**
    - Maintains a single `StateFlow<UiState>`
    - State updates are the only way to communicate with UI
    - Exposes `onEvent(event: UiEvent)` function for user actions
2. **Business Logic:**
    - ViewModels are **thin orchestrators** that delegate to UseCases
    - Never hold `Context` directly
    - Use `@StringRes Int` for messages (resolve in Screen via `stringResource()`)
3. **Dispatcher Injection:**
    - Inject `CoroutineDispatcher` via Hilt (`@IoDispatcher`, `@DefaultDispatcher`)
    - Never hardcode `Dispatchers.IO` or `Dispatchers.Default`
4. **Context Isolation:**
    - Use `PermissionChecker` interface for permission checks
    - Use resource IDs for strings/messages, resolve in composables

### Screen/Content Split

**Critical Separation Pattern:**

#### `[Feature]Screen.kt`

- Navigation entry point
- Collects state: `val uiState by viewModel.uiState.collectAsStateWithLifecycle()`
- Handles side effects: `LaunchedEffect` for `UiEffect` channel
- Manages navigation
- Resolves resource IDs to actual strings/colors
- Calls `[Feature]Content` with plain data

#### `[Feature]Content.kt`

- **Pure UI** - No ViewModel reference allowed
- Accepts `uiState: UiState` and `onEvent: (UiEvent) -> Unit` as parameters
- Fully previewable
- Contains the actual Compose layout
- Must have `@Preview` annotations for Light/Dark themes

**Example:**

```kotlin
// TasksScreen.kt (✓ Correct)
@Composable
fun TasksScreen(
    viewModel: TasksViewModel = hiltViewModel(),
    onNavigateToDetail: (Long) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.uiEffect.collect { effect ->
            when (effect) {
                is UiEffect.NavigateToDetail -> onNavigateToDetail(effect.taskId)
            }
        }
    }

    TasksContent(
        uiState = uiState,
        onEvent = viewModel::onEvent
    )
}

// TasksContent.kt (✓ Correct)
@Composable
fun TasksContent(
    uiState: TasksUiState,
    onEvent: (TasksUiEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    // Pure UI implementation
}
```

## Jetpack Compose Rules

### Resource Management

- **Hardcoded Strings:** Strictly forbidden
- Use `stringResource(R.string.resource_id)` for strings
- Use `quantityStringResource()` for plurals
- Use `MaterialTheme.colorScheme.*` for colors
- No hex color codes in composables
- **Icons:** Always use **Material Symbols Rounded** (never sharp variants) for any added or updated vector drawables in `app/src/main/res/drawable/`:
  - **Outlined Rounded (`fill=0`)** for UI chrome, Settings, Cloud Account, secondary actions, and metadata rows.
  - **Filled Rounded (`fill=1`)** for entity/badge icons (`TempoIcon` for habits and categories), onboarding heroes, active/selected states, alerts (`ic_warning`, `ic_check_circle`), and editor/playback actions.
  - **Stateful/selectable navigation destinations** keep separate filled (selected) and outlined (unselected) rounded variants.
  - When a shared icon appears in both UI chrome and `TempoIcon`, keep the base name outlined (`ic_calendar.xml`) and pair it with a `*_filled.xml` counterpart (`ic_calendar_filled.xml`) for `TempoIcon`.

### Accessibility

- **Touch Targets:** Minimum 48dp for interactive elements
- **Content Descriptions:** Mandatory for all icons and images
- Use `Modifier.semantics { contentDescription = "..." }` when needed

### Previews

Every `Content` composable must have:

- `@Preview` annotation for different themes (Light/Dark)
- Use `PreviewParameterProvider` for state variations
- Device specification: `@Preview(device = "id:pixel_9")`

New or modified **internal composables** (headers, separators, dialogs, cards, etc.) must also
include `@Preview` functions to enable visual verification in Android Studio without running the
full app.

**`@Preview` composables never live in the main source set.** Development previews go under
`src/debug/`, in a `[Feature]ContentPreviews.kt` file mirroring the main package structure.

The one other home for a `@Preview` is `src/screenshotTest/`, which holds the `@PreviewTest`
previews backing the committed reference images. Those are a CI gate, not a development aid —
see [`TESTING.md` → Screenshot Tests](TESTING.md#screenshot-tests-appsrcscreenshottest). Keep the
two sets separate: `src/debug/` previews stay free to retune, screenshot-test previews are pinned.

**Example:**

```kotlin
@Preview(name = "Light Mode", device = "id:pixel_9")
@Preview(name = "Dark Mode", device = "id:pixel_9", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TasksContentPreview(
    @PreviewParameter(TasksUiStateProvider::class) uiState: TasksUiState
) {
    TempoTheme {
        TasksContent(
            uiState = uiState,
            onEvent = {}
        )
    }
}
```

### Performance

- Use `remember` for expensive calculations
- Use `derivedStateOf` for computed state
- Use `key()` in loops for stable identity
- Avoid recomposition by hoisting state appropriately

## Navigation 3 Specifics

### Type-Safe Routes

- Routes are **data classes/objects**, not strings
- Must be annotated with `@Serializable` from kotlinx.serialization
- Navigation logic lives in `core/ui/navigation/`

**Example:**

```kotlin
@Serializable
data class TaskDetailRoute(val taskId: Long)

@Serializable
object TasksRoute

// Navigation
navController.navigate(TaskDetailRoute(taskId = 123))
```

### Navigation Setup

- Define all routes in a central navigation file
- Use `NavHost` with type-safe navigation
- Pass navigation callbacks to screens, not NavController

## UI Extensions

### Android-Specific Properties

Domain models stay pure Kotlin. Android-specific properties (colors, string resources) live as *
*extension properties** in `core/ui/util/`.

**Example:**

```kotlin
// core/ui/util/PriorityExtensions.kt
val Priority.color: Color
@Composable get() = when (this) {
    Priority.HIGH -> MaterialTheme.colorScheme.error
    Priority.MEDIUM -> MaterialTheme.colorScheme.primary
    Priority.LOW -> MaterialTheme.colorScheme.secondary
}

val Priority.titleResId: Int
get() = when (this) {
    Priority.HIGH -> R.string.priority_high
    Priority.MEDIUM -> R.string.priority_medium
    Priority.LOW -> R.string.priority_low
}
```

## Adaptability

**Adaptability is a default consideration, not an optional phase.** Every UI issue, proposal and
implementation states how the surface behaves across window size classes — even when the answer is
"identical everywhere". Silence is not an acceptable answer, because it is indistinguishable from
having not thought about it.

- Resolve size classes with `currentWindowAdaptiveInfo()`. Never read screen dimensions from
  `LocalConfiguration` to make layout decisions.
- The app uses a **floating rail**, not a bottom navigation bar. The rail is top-left anchored and
  ordered by importance: primary Add action, then navigation tabs, then contextual secondary actions.
- Established breakpoints: collapsed icon rail at 600–1199dp, labeled rail at ≥1200dp, modal side
  sheet at ≥840dp width or <480dp height, docked supporting pane at ≥1200dp.
- **A fixed item or size constant is a red flag.** Anything tuned to "what fits on screen" is tuned
  to one screen. Derive it per size class, or state explicitly why one value is correct everywhere.
- Large windows come with pointers and keyboards. Consider hover, focus order and Escape-to-dismiss
  rather than treating them as a later pass.
- Growing an icon or badge footprint has repeatedly broken constrained-width instrumented tests.
  Verify at 360dp, not only in previews.

## Checklist for AI

Before completing a UI task, verify (see also the release-gate
[visual consistency checklist](../design/release-visual-consistency-checklist.md) when preparing
a release or reviewing UI-heavy changes):

- [ ] Is the behaviour at compact, medium and expanded widths stated, even if unchanged?
- [ ] Are size-class decisions made with `currentWindowAdaptiveInfo()` rather than raw configuration?
- [ ] Is every "what fits on screen" constant derived per size class, or justified as universal?

- [ ] Is `UiState` immutable with `val` properties?
- [ ] Are we using `kotlinx.collections.immutable` collections?
- [ ] Is the ViewModel reference kept out of `*Content` composables?
- [ ] Do all strings use `stringResource()`?
- [ ] Are all icons accessible with content descriptions?
- [ ] Are any added/updated icons **Material Symbols Rounded** using the semantic fill rule (outlined rounded for UI chrome/Settings/metadata; filled rounded for `TempoIcon`, heroes, active/selected states, and alerts; separate filled/outlined rounded variants for stateful navigation)?
- [ ] Does the UI use Material3 design tokens?
- [ ] Is business logic kept out of composables?
- [ ] Are routes `@Serializable` type-safe objects?
- [ ] Do `*Content` composables have `@Preview` annotations?
- [ ] Do new/modified internal composables (headers, dialogs, cards) have `@Preview` annotations?
- [ ] Are Android-specific extensions in `core/ui/util/`?
