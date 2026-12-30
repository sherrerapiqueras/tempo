# Vector Icon Style Specification

## Purpose

Ensures all in-app vector icon drawables under `app/src/main/res/drawable/` follow Tempo's filled, rounded Material Symbols standard with consistent sizing, Compose/View Light & Dark tinting compatibility, RTL mirroring for directional icons, and explicit exceptions for stateful navigation destinations.

## ADDED Requirements

### Requirement: Filled rounded Material Symbols convention for app icons

All standard in-app icon drawables matching `app/src/main/res/drawable/ic_*.xml` (excluding `ic_launcher_foreground.xml` and `ic_add_task_widget_preview.xml`) SHALL use curved rounded Material Symbols vector paths rather than sharp polygon-only outlines. Non-stateful icons SHALL use the filled rounded style (`fill=1`).

#### Scenario: Standard icon drawable conforms to vector attributes

- **WHEN** an in-app `ic_*.xml` drawable is parsed from `app/src/main/res/drawable/`
- **THEN** its root `<vector>` declares `android:width="24dp"`, `android:height="24dp"`, and `android:tint="?android:attr/colorControlNormal"`
- **AND** every `<path>` element declares `android:fillColor="@android:color/white"`
- **AND** every `<path>` `android:pathData` contains curved path commands (`Q`/`q`, `C`/`c`, or `A`/`a`)

#### Scenario: Non-stateful TempoIcon picker entry uses filled rounded artwork

- **WHEN** `ic_palette_outlined.xml` is rendered for `TempoIcon.PALETTE_OUTLINED`
- **THEN** it retains its filename and persisted icon key `"palette_outlined"` for compatibility
- **AND** its vector artwork uses the filled rounded Material Symbols `palette` path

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
