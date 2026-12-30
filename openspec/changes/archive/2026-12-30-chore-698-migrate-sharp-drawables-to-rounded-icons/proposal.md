# Proposal: Audit and Migrate Vector Drawables to Semantic Hybrid Material Symbols Rounded

## Why

GitHub issue `#698` tracks a repository-wide audit of all vector drawables under `app/src/main/res/drawable/` to remove legacy sharp / `materialsymbolsoutlined` glyphs and adopt a single cohesive **Material Symbols Rounded** family. During device verification on Pixel 7, forcing `fill=1` across UI chrome (Settings, Cloud Account, metadata rows) felt visually heavy against Tempo's calm tonal surfaces. This change adopts the **Semantic Hybrid** convention: one rounded family (`Material Symbols Rounded`, zero sharp variants) where `FILL` carries visual meaning.

## What Changes

- Migrate all sharp / legacy `24x24` / `materialsymbolsoutlined` drawables to **Material Symbols Rounded** (`960x960` viewport, `24dp`, `android:tint="?android:attr/colorControlNormal"`, `android:fillColor="@android:color/white"`, `android:autoMirrored="true"` on `ic_arrow_back.xml` and `ic_chevron_right.xml`).
- Apply **semantic fill**:
  - **Outlined Rounded (`fill=0`, `default`) — 19 UI-chrome/Settings/metadata drawables:** `ic_beach_access`, `ic_calendar`, `ic_calendar_add_on`, `ic_cloud`, `ic_content_copy`, `ic_dark_mode`, `ic_description`, `ic_event`, `ic_feedback`, `ic_image`, `ic_info`, `ic_light_mode`, `ic_notifications`, `ic_picture_as_pdf`, `ic_settings`, `ic_shield`, `ic_smartphone`, `ic_timer`, `ic_verified_user`.
  - **Filled Rounded (`fill=1`)** for all 72 `TempoIcon` entries (habits & categories), onboarding heroes (`ic_palette`), active/selected states, alerts (`ic_warning`, `ic_check_circle`), and editor/playback actions.
  - **3 new `*_filled` counterparts** for shared UI-chrome / `TempoIcon` entries: `ic_notifications_filled.xml`, `ic_shield_filled.xml`, `ic_timer_filled.xml` (alongside existing `ic_calendar_filled.xml` and `ic_event_filled.xml`).
  - Wire `TempoIcon.CALENDAR`, `EVENT`, `TIMER`, `REMIND`, and `SHIELD` to their `*_filled` drawables without changing any persisted `iconName` keys.
  - **3 stateful navigation outlined exceptions** retained (`ic_focus_outlined`, `ic_routine_outlined`, `ic_tasks_outlined`) paired with filled counterparts (`ic_focus`, `ic_routine`, `ic_tasks`).
  - **11 custom/widget/launcher drawables** retained unchanged.
- Update `docs/agents/UI_UX.md` with the semantic hybrid **Material Symbols Rounded** rule.
- Update `VectorDrawableAuditTest.kt` to enforce the vector contract, curved commands, RTL mirroring, stateful navigation pairs, and shared `*_filled` `TempoIcon` wiring.
- Keep `app/src/screenshotTestDebug/reference/` identical to `main` (since `ic_calendar_add_on.xml` stays outlined rounded).

### Non-Goals

- Deleting unused drawables (`ic_wifi.xml`).
- Renaming `TempoIcon` enum entries or persisted icon keys (including `palette_outlined` / `ic_palette_outlined.xml`).
- Modifying custom widget graphics, card shapes, or launcher foreground artwork.
- Changing layouts, spacing, or component structure across window size classes.

### Adaptive Behavior

Behavior across compact, medium, and expanded window size classes is **identical everywhere** because every migrated drawable preserves the `24dp x 24dp` intrinsic size and layout constraints do not change.

## Capabilities

### New Capabilities

- `vector-icon-style`: Standardizes in-app `ic_*.xml` vector drawables to Material Symbols Rounded with semantic fill (outlined UI chrome, filled `TempoIcon`/active/alert states, paired `*_filled` counterparts for shared icons, RTL mirroring, and explicit stateful navigation outlined exceptions).

### Modified Capabilities

- None.

## Impact

- Vector drawables under `app/src/main/res/drawable/` (59 migrated/updated + 3 new `*_filled.xml` counterparts)
- `app/src/main/java/com/mandrecode/tempo/core/ui/theme/TempoIcon.kt` (5 shared entries wired to `*_filled`)
- `docs/agents/UI_UX.md`
- `app/src/test/java/com/mandrecode/tempo/core/ui/theme/VectorDrawableAuditTest.kt`
- Screenshot test references unchanged from `main`
- Issue reference: `#698`
