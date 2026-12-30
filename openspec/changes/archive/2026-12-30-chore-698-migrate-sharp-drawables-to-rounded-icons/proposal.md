# Proposal: Audit and Migrate Sharp Vector Drawables to Filled Rounded Material Symbols

## Why

GitHub issue `#698` tracks a repository-wide audit of all vector drawables under `app/src/main/res/drawable/` to align with the icon standard documented in `docs/agents/UI_UX.md`: Material Icons / Material Symbols in the **filled, rounded** style (never sharp variants), preserving separate filled/outlined rounded pairs only for stateful/selectable navigation destinations. Currently, 59 of the 140 drawables mix legacy 24x24 sharp Material Icons, 960x960 `materialsymbolsoutlined` glyphs (sharp corners and/or unfilled), and unfilled `materialsymbolsrounded` glyphs on non-stateful icons.

## What Changes

- Audit all **140** XML drawables under `app/src/main/res/drawable/`:
  - **59 migrated** to official Google Material Symbols Rounded (`fill=1`, `24px` source converted to `960x960` viewport):
    - Group A (13): legacy `24x24` sharp / non-rounded / outlined Material Icons (`ic_arrow_back`, `ic_attach_file`, `ic_chevron_right`, `ic_description`, `ic_expand_less`, `ic_expand_more`, `ic_feedback`, `ic_image`, `ic_info`, `ic_palette`, `ic_picture_as_pdf`, `ic_star`, `ic_wifi`).
    - Group B (16): `960x960` sharp `materialsymbolsoutlined` (`fill1`) icons (`ic_checklist`, `ic_code`, `ic_directions_bike`, `ic_diversity_3`, `ic_event_filled`, `ic_flight`, `ic_hiking`, `ic_history`, `ic_pool`, `ic_recycling`, `ic_refresh`, `ic_remove`, `ic_self_improvement`, `ic_sports_gymnastics`, `ic_translate`, `ic_trending_up`).
    - Group C (20): `960x960` sharp & unfilled `materialsymbolsoutlined` (`default`) icons (`ic_bedtime`, `ic_celebration`, `ic_chat`, `ic_cleaning_services`, `ic_directions_car`, `ic_edit_note`, `ic_event`, `ic_lunch_dining`, `ic_medical_services`, `ic_medication`, `ic_military_tech`, `ic_no_food`, `ic_photo_camera`, `ic_potted_plant`, `ic_psychology`, `ic_savings`, `ic_shopping_cart`, `ic_timer`, `ic_verified_user`, `ic_videocam`).
    - Group D (10): `960x960` unfilled `materialsymbolsrounded` (`default`) non-stateful icons (`ic_account_balance_wallet`, `ic_beach_access`, `ic_calendar`, `ic_calendar_add_on`, `ic_cloud`, `ic_local_laundry_service`, `ic_monitor_weight`, `ic_nutrition`, `ic_palette_outlined`, `ic_smartphone`).
  - **67 already compliant** filled rounded icons retained unchanged (including `ic_content_copy.xml` and `ic_warning.xml`).
  - **3 stateful navigation outlined exceptions** retained unchanged (`ic_focus_outlined.xml`, `ic_routine_outlined.xml`, `ic_tasks_outlined.xml`), paired with filled rounded counterparts (`ic_focus.xml`, `ic_routine.xml`, `ic_tasks.xml`).
  - **11 custom/widget/launcher drawables** retained unchanged (`ic_launcher_foreground.xml`, `ic_add_task_widget_preview.xml`, `widget_card_*.xml`, `widget_check_done.xml`, `widget_check_idle.xml`, `widget_flag_*.xml`).
- Standardize all migrated drawables to `android:width="24dp"`, `android:height="24dp"`, `android:tint="?android:attr/colorControlNormal"`, `android:viewportWidth="960"`, `android:viewportHeight="960"`, and `android:fillColor="@android:color/white"`, with `android:autoMirrored="true"` on directional navigation icons (`ic_arrow_back.xml`, `ic_chevron_right.xml`).
- Add a JVM regression test (`VectorDrawableAuditTest.kt`) enforcing the drawable contract, curve presence, RTL mirroring on directional arrows, and stateful navigation pairs.
- Regenerate and visually review affected Compose Preview screenshot test references under `app/src/screenshotTestDebug/reference/`.

### Non-Goals

- Deleting unused drawables (`ic_calendar_filled.xml`, `ic_event_filled.xml`, `ic_wifi.xml`).
- Renaming `TempoIcon` enum entries or persisted icon keys (in particular, `ic_palette_outlined.xml` and `TempoIcon.PALETTE_OUTLINED` keep their names for persisted habit/category compatibility while the glyph is updated to filled rounded `palette`).
- Modifying custom widget graphics, card shapes, or launcher foreground artwork.
- Changing layouts, spacing, or component structure across window size classes.

### Adaptive Behavior

Behavior across compact, medium, and expanded window size classes is **identical everywhere** because every migrated drawable preserves the `24dp x 24dp` intrinsic size and layout constraints do not change.

## Capabilities

### New Capabilities

- `vector-icon-style`: Standardizes in-app `ic_*.xml` vector drawables to Material Symbols Rounded (filled) with consistent viewport, tinting, RTL mirroring, and explicit stateful navigation outlined exceptions.

### Modified Capabilities

- None.

## Impact

- 59 XML files under `app/src/main/res/drawable/`
- New unit test `app/src/test/java/com/mandrecode/tempo/core/ui/theme/VectorDrawableAuditTest.kt`
- Affected screenshot reference PNGs under `app/src/screenshotTestDebug/reference/`
- Issue reference: `#698`
