# Design

## Context

See [proposal.md](proposal.md) for motivation. `TempoBottomNavigation` renders a single frosted-glass outer container (`Surface` with `Modifier.glass(FloatingToolbarShape)`) containing one of three slot arrangements based on window size class:

- `BottomBarPill` (Compact, `< 600 dp`): horizontal `Row` of 3 `TempoTab` items where the selected item expands horizontally to show its label (`AnimatedVisibility` with `NavigationLabelSpring`).
- `CompactRailPill` (Medium / Expanded, `600–1199 dp`): vertical `Column` of 48 × 48 dp icon-only items.
- `ExpandedRailPill` (Large / Extra-large, `≥ 1200 dp`): vertical `Column` of 220 dp × 48 dp labeled rows.

Currently, each tab button owns its own `Surface` and independently fades its background color between `primary` and `Color.Transparent`. Additionally:
- Each tab button uses `rememberPressableButtonAnimation` to pull its corner radius from `24.dp` down to `12.dp` while held.
- On rail layouts, `SettingsRoute` can be active, meaning `selectedIndex == -1` inside the navigation pill.
- When a focus session is active and `currentRoute != FocusRoute`, `FocusSessionChip` occupies the `TempoTab.FOCUS` slot with its own `tertiaryContainer` surface.
- The `glass-material` spec requires zero frames rendered while the UI is idle.

## Goals / Non-Goals

**Goals:**
- Draw a single `primary`-coloured indicator shape behind the tab items in all three layout variants (`BottomBarPill`, `CompactRailPill`, `ExpandedRailPill`).
- Drive the indicator's leading and trailing edges with asymmetric spring physics so it stretches organically in the direction of travel and snaps cleanly onto the target item's exact bounds.
- Keep the indicator synchronized with the active tab's expanding/collapsing label width on `BottomBarPill` and with press-state corner pull (`FloatingToolbarPressedRadius`).
- Ensure zero frames are scheduled once the springs settle.
- Preserve existing semantics (`contentDescription`, touch target ≥ 48 dp, reselect behavior, haptics, and `FocusSessionChip` slot).

**Non-Goals:**
- Adding third-party animation or shape libraries.
- Changing the glass outer pill shape, blur pipeline, or `FocusSessionChip` color/countdown rules.
- Adding drag-to-scrub gesture navigation (can be evaluated separately if desired).
- Changing non-navigation floating controls (`AddActionButton`, `SortButton`, `SettingsRailButton`).

## Decisions

### 1. Single shared indicator drawn in a container `Box` behind measured tab slots
- **Decision:** Wrap the `Row` (bottom bar) or `Column` (rails) in a `Box` where each slot reports its bounds relative to the container (`IntRect` / `Rect` via `Modifier.onPlaced` using `coordinates.positionInParent()` and `coordinates.size`). Draw the single `primary` indicator directly inside the container's `drawBehind` (or a dedicated background layer behind the `Row`/`Column`), while individual tab buttons keep `Color.Transparent` containers (retaining their clickable ripple, press interaction source, and `contentColor` animation).
- **Rationale:** Because `BottomBarPill` dynamically resizes the active tab via `AnimatedVisibility(expandHorizontally/shrinkHorizontally)`, measuring each slot's live `positionInParent` + `size` lets the indicator track both slot-to-slot travel AND the simultaneous width change of the expanding/collapsing pill without duplicating layout math.
- **Alternatives considered:**
  - *Custom `SubcomposeLayout` / `Layout`*: Adds complexity with `AnimatedVisibility` children and `FocusSessionChip` slot replacement without offering better accuracy than `onPlaced` bounds inside the parent `Box`.
  - *Index-based fixed offset math*: Breaks on `BottomBarPill` because tabs have unequal, dynamically animating widths (unselected 48 dp vs selected 48 dp + label width, plus optional expanded `FocusSessionChip`).

### 2. Asymmetric leading/trailing edge springs (Elastic / Liquid-Stretch)
- **Decision:** Animate the indicator along its primary axis using two separate `Animatable<Float, AnimationVector1D>` edge values (`startEdge`, `endEdge`) — representing `left`/`right` on `BottomBarPill` and `top`/`bottom` on `CompactRailPill`/`ExpandedRailPill` — plus a pure helper that selects the spring spec for each edge based on travel direction:
  - **Moving forward (`targetCenter > currentCenter`):** `endEdge` (leading) uses a snappier spring (`stiffness = Spring.StiffnessMedium`, `dampingRatio = 0.78f`); `startEdge` (trailing) uses a softer spring (`stiffness = Spring.StiffnessLow`, `dampingRatio = 0.85f`).
  - **Moving backward (`targetCenter < currentCenter`):** `startEdge` (leading) uses the snappier spring; `endEdge` (trailing) uses the softer spring.
  - **Same-slot resize (e.g. label width settling or orientation/density layout pass):** both edges track smoothly with the standard spring (or `snapTo` on initial placement so the indicator never flies in from `0f` on first composition).
- **Rationale:** Independent leading/trailing springs produce the liquid-stretch "moving shape" feel of Pixel Now Playing / Buna using only standard Compose `Animatable` springs, naturally settle to exact target pixels with zero idle frames, and remain interruptible when the user taps rapidly across tabs.
- **Alternatives considered:**
  - *Single `offset` + `width` spring (Approach A)*: Feels rigid; lacks the expressive stretch across the gap between tabs.
  - *`RoundedPolygon` / `Morph` polygon travel (Approach C)*: Looks awkward around wide labeled tabs on `BottomBarPill` and adds shape complexity not needed for a clean glass pill.

### 3. First-frame snap, clamping, and Settings-active hide/show
- **Decision:**
  - On first composition (before any previous slot was drawn), `snapTo` the measured target bounds immediately so opening the app never animates from `(0, 0)`.
  - Clamp rendered `startEdge`/`endEdge` to `[0f, containerMainAxisSize]` and ensure `endEdge >= startEdge` so spring overshoot on rapid taps never clips outside the inner padding or draws an inverted rect.
  - When `selectedIndex == -1` (Settings active on a rail), animate an `indicatorAlpha` / `indicatorScale` to `0f` (hidden), and when returning to a tab, snap the indicator to the new tab's bounds before scaling/fading back in so it doesn't fly across from a stale pre-Settings tab.
  - Forward the currently selected tab's pressed corner radius (`FloatingToolbarPressedRadius` when held, `FloatingToolbarItemSize / 2` at rest) to the shared indicator so press feedback still pulls the active pill's corners in smoothly.

### 4. Testability via pure state/physics helpers
- **Decision:** Extract pure Kotlin helpers (e.g., direction/spring selection, clamped indicator rect calculation, RTL-safe horizontal edge handling) into an internal file in `core/ui/navigation/` so unit tests can verify edge clamping, direction detection, and initial-snap rules deterministically without flaky animation timing.

## Risks / Trade-offs

- **[Risk] First-frame flash if indicator waits for `onPlaced` before drawing** → Mitigation: Track whether the selected slot's bounds have been measured; `snapTo` on first measurement within the same frame pass and keep `indicatorAlpha` at `1f` once placed (same frame before draw).
- **[Risk] Rapid tab switching causes the indicator to lag or overshoot the container** → Mitigation: Cancel/replace in-flight edge `animateTo` coroutines on target change (via `LaunchedEffect` keyed on target bounds/index) and clamp drawn coordinates to the inner slot area.
- **[Risk] `FocusSessionChip` overlap during transition away from Focus** → Mitigation: `FocusSessionChip` draws its own opaque `tertiaryContainer` `Surface` above the background indicator layer, so as the `primary` indicator leaves the Focus slot toward Tasks/Routines it cleanly slides out from behind the session chip.
- **[Risk] Screenshot test diffs** → Mitigation: At rest, the settled indicator occupies the exact same bounds, color (`primary`), and corner radius (`24.dp`) as the previous per-item `Surface`, so resting screenshots remain pixel-identical; run `./gradlew validateDebugScreenshotTest` to confirm.
