# Proposal

## Why

GitHub issue #630 requests animating the floating navigation pill (`navPill`) with moving shapes, inspired by the Pixel Now Playing app and Buna. Today, switching top-level tabs fades each tab's `primary` background in and out independently in place, which feels disconnected compared to the fluid, spring-driven motion of the rest of Tempo's floating chrome.

## What Changes

- Replace the per-tab fading `primary` background fill in `TempoBottomNavigation` with a **single shared elastic moving pill indicator** drawn behind the tab items.
- Animate the indicator with asymmetric spring physics (leading edge faster than trailing edge) so the active shape stretches organically toward the newly selected tab and snaps smoothly into its bounds as the target label expands and the previous label collapses.
- Apply the same moving-indicator motion across all adaptive layout tiers:
  - **Compact (< 600 dp, bottom bar):** horizontal elastic glide and width morph as the active tab expands to show its name.
  - **Medium / Expanded (600–1199 dp, compact rail):** vertical elastic glide between icon-only slots, scaling/fading out cleanly when Settings is active on the rail.
  - **Large / Extra-large (≥ 1200 dp, expanded rail):** vertical elastic glide between full-width labeled rows, scaling/fading out cleanly when Settings is active on the rail.
- Preserve existing behavior for the active `FocusSessionChip` slot (when a focus session is running away from Focus, the indicator glides smoothly out of/into the Focus slot without overlapping the tertiary session chip), press-state corner pull (`FloatingToolbarPressedRadius`), haptic ticks, reselect behavior, and zero-frame idle rendering.

## Capabilities

### New Capabilities

_(None — this refines the existing floating navigation pill requirement in `glass-material`.)_

### Modified Capabilities

- `glass-material`: Update the "The selected tab shows its name" requirement so the active tab highlight is a single moving elastic pill shape that travels between tabs on both the bottom bar and vertical rails rather than independent per-tab fades.

## Impact

- **UI (`:app`):** `app/src/main/java/com/mandrecode/tempo/core/ui/navigation/TempoBottomNavigation.kt` (and a focused internal helper if needed for indicator bounds/animation state).
- **Tests:** Existing `TempoBottomNavigationReselectTest` plus new Compose UI / unit tests covering indicator state and bounds transitions; screenshot tests validated via `./gradlew validateDebugScreenshotTest`.
- **Dependencies:** None (pure Jetpack Compose animation & layout APIs).
- **Backend / Domain / Data:** No changes.
