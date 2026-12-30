# Vector Icon Style Specification

## Purpose

Ensures all in-app vector icon drawables under `app/src/main/res/drawable/` follow Tempo's semantic hybrid **Material Symbols Rounded** standard: consistent sizing, Compose/View Light & Dark tinting compatibility, RTL mirroring for directional icons, outlined rounded chrome for UI/Settings/metadata, filled rounded icons for `TempoIcon` entities/badges and active/alert states, and explicit filled/outlined pairs for stateful navigation destinations.

## ADDED Requirements

### Requirement: Material Symbols Rounded convention with semantic fill

All standard in-app icon drawables matching `app/src/main/res/drawable/ic_*.xml` (excluding `ic_launcher_foreground.xml` and `ic_add_task_widget_preview.xml`) SHALL use curved rounded Material Symbols vector paths (`Material Symbols Rounded`) rather than sharp polygon-only outlines.

- **UI chrome, Settings, Cloud Account, secondary actions, and metadata** SHALL use the outlined rounded style (`fill=0`, `default`).
- **Entity/badge icons (`TempoIcon` for habits and categories), onboarding heroes, active/selected states, alerts, and editor/playback actions** SHALL use the filled rounded style (`fill=1`).
- **Pure-stroke icons** (arrows, chevrons, add, close, remove, check, attach, sync, refresh, repeat, etc.) share identical rounded geometry in both styles.

#### Scenario: Standard icon drawable conforms to vector attributes

- **WHEN** an in-app `ic_*.xml` drawable is parsed from `app/src/main/res/drawable/`
- **THEN** its root `<vector>` declares `android:width="24dp"`, `android:height="24dp"`, and `android:tint="?android:attr/colorControlNormal"`
- **AND** every `<path>` element declares `android:fillColor="@android:color/white"`
- **AND** every `<path>` `android:pathData` contains curved path commands (`Q`/`q`, `C`/`c`, or `A`/`a`)

#### Scenario: Non-stateful TempoIcon picker entry uses filled rounded artwork

- **WHEN** `ic_palette_outlined.xml` is rendered for `TempoIcon.PALETTE_OUTLINED`
- **THEN** it retains its filename and persisted icon key `"palette_outlined"` for compatibility
- **AND** its vector artwork uses the filled rounded Material Symbols `palette` path

### Requirement: Shared UI chrome and TempoIcon entries maintain paired filled counterparts

When an icon is used both as UI chrome/metadata and as a `TempoIcon` entity/badge icon, the base drawable (`ic_<name>.xml`) SHALL use the outlined rounded variant (`fill=0`) and a paired `ic_<name>_filled.xml` drawable (`fill=1`) SHALL be wired into `TempoIcon`.

#### Scenario: Shared icon pairs exist and TempoIcon points to filled drawables

- **WHEN** the drawable inventory and `TempoIcon` enum are audited
- **THEN** `ic_calendar.xml`/`ic_calendar_filled.xml`, `ic_event.xml`/`ic_event_filled.xml`, `ic_timer.xml`/`ic_timer_filled.xml`, `ic_notifications.xml`/`ic_notifications_filled.xml`, and `ic_shield.xml`/`ic_shield_filled.xml` all exist
- **AND** `TempoIcon.CALENDAR`, `TempoIcon.EVENT`, `TempoIcon.TIMER`, `TempoIcon.REMIND`, and `TempoIcon.SHIELD` reference their respective `*_filled` drawables

### Requirement: Directional navigation icons mirror automatically in RTL

Directional navigation icons SHALL enable `android:autoMirrored="true"` so back and forward affordances flip properly in right-to-left locales.

#### Scenario: Directional arrow drawables support RTL mirroring

- **WHEN** `ic_arrow_back.xml` or `ic_chevron_right.xml` is parsed
- **THEN** the root `<vector>` declares `android:autoMirrored="true"`

### Requirement: Stateful navigation destination icon pairs retain outlined rounded variants

Selectable/stateful navigation bar and rail destinations SHALL maintain distinct filled (selected) and outlined (unselected) rounded vector drawables.

#### Scenario: Navigation tab icon pairs exist in both styles

- **WHEN** the drawable inventory is audited
- **THEN** `ic_focus.xml` / `ic_focus_outlined.xml`, `ic_routine.xml` / `ic_routine_outlined.xml`, and `ic_tasks.xml` / `ic_tasks_outlined.xml` are all present and follow the `24dp` tintable vector contract
