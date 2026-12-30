# Design: Vector Drawable Audit & Migration (`#698`)

## Full 140-Drawable Audit Classification

All 140 XML files in `app/src/main/res/drawable/` were geometrically audited (Hausdorff distance + visual contact sheets) against Google's official Material Symbols CDN (`materialsymbolsrounded` and `materialsymbolsoutlined`, `fill1` and `default` variants).

| Category | Count | Action |
|:---|---:|:---|
| Group A: Legacy `24x24` sharp / non-rounded / outlined Material Icons | 13 | Migrate to `materialsymbolsrounded` `fill1` (`960x960`) |
| Group B: `960x960` sharp `materialsymbolsoutlined` (`fill1`) | 16 | Migrate to `materialsymbolsrounded` `fill1` (`960x960`) |
| Group C: `960x960` sharp & unfilled `materialsymbolsoutlined` (`default`) | 20 | Migrate to `materialsymbolsrounded` `fill1` (`960x960`) |
| Group D: `960x960` unfilled `materialsymbolsrounded` (`default`), non-stateful | 10 | Migrate to `materialsymbolsrounded` `fill1` (`960x960`) |
| Already compliant filled rounded icons (incl. `ic_content_copy`, `ic_warning`) | 67 | Keep unchanged |
| Stateful navigation outlined exceptions (`ic_focus_outlined`, `ic_routine_outlined`, `ic_tasks_outlined`) | 3 | Keep unchanged |
| Custom / widget / launcher drawables (`ic_launcher_foreground`, `ic_add_task_widget_preview`, `widget_card_*`, `widget_check_*`, `widget_flag_*`) | 11 | Keep unchanged |
| **Total** | **140** | **59 migrated, 81 retained** |

## Migrated Drawables (59)

- **Group A (13):** `ic_arrow_back` (`arrow_back`, `autoMirrored="true"`), `ic_attach_file` (`attach_file`), `ic_chevron_right` (`chevron_right`, `autoMirrored="true"`), `ic_description` (`description`), `ic_expand_less` (`keyboard_arrow_up`), `ic_expand_more` (`keyboard_arrow_down`), `ic_feedback` (`feedback`), `ic_image` (`image`), `ic_info` (`info`), `ic_palette` (`palette`), `ic_picture_as_pdf` (`picture_as_pdf`), `ic_star` (`star`), `ic_wifi` (`wifi`).
- **Group B (16):** `ic_checklist`, `ic_code`, `ic_directions_bike`, `ic_diversity_3`, `ic_event_filled` (`event`), `ic_flight`, `ic_hiking`, `ic_history`, `ic_pool`, `ic_recycling`, `ic_refresh`, `ic_remove`, `ic_self_improvement`, `ic_sports_gymnastics`, `ic_translate`, `ic_trending_up`.
- **Group C (20):** `ic_bedtime`, `ic_celebration`, `ic_chat`, `ic_cleaning_services`, `ic_directions_car`, `ic_edit_note`, `ic_event`, `ic_lunch_dining`, `ic_medical_services`, `ic_medication`, `ic_military_tech`, `ic_no_food`, `ic_photo_camera`, `ic_potted_plant`, `ic_psychology`, `ic_savings`, `ic_shopping_cart`, `ic_timer`, `ic_verified_user`, `ic_videocam`.
- **Group D (10):** `ic_account_balance_wallet`, `ic_beach_access`, `ic_calendar` (`calendar_month`), `ic_calendar_add_on`, `ic_cloud`, `ic_local_laundry_service`, `ic_monitor_weight`, `ic_nutrition`, `ic_palette_outlined` (`palette`), `ic_smartphone`.

## SVG → Android VectorDrawable Conversion Invariants

Google Material Symbols SVGs use `viewBox="0 -960 960 960"`, whereas Tempo's Android VectorDrawables use `viewportWidth="960" viewportHeight="960"`.

1. **Y-axis translation:** Every absolute Y coordinate is shifted by `+960`. Relative Y deltas (`l`, `v`, `q`, `t`, `c`, `s`, `a`) remain unchanged.
2. **Initial lowercase `m` rule:** Per the SVG path grammar, an initial lowercase `m` at the start of `pathData` specifies an **absolute** move-to point; its Y coordinate MUST be shifted by `+960` (emitted as `M`), while subsequent coordinate pairs in the same `m` command remain relative deltas.
3. **Curve preservation:** Smooth curve commands (`Q`/`q`, `T`/`t`, `C`/`c`, `S`/`s`) are converted cleanly to absolute coordinates (or kept with accurate reflection for `T`/`t`) and verified back against the source SVG via Hausdorff distance `<= 0.1` and `[0, 960]` bounding-box assertion.
4. **Tinting & theme compatibility:** Every migrated XML sets `android:tint="?android:attr/colorControlNormal"` and `android:fillColor="@android:color/white"`, ensuring Compose `Icon(..., tint = ...)` and View `ImageView` tinting work identically in Light and Dark themes.
5. **Compatibility invariant:** `ic_palette_outlined.xml` retains its filename and `TempoIcon.PALETTE_OUTLINED` enum entry so persisted Room records storing `"palette_outlined"` continue resolving cleanly.
6. **Transaction & scheduler boundaries:** Not applicable — this change touches only static drawable XML resources, a JVM audit test, and screenshot test reference images.
7. **Adaptive layout impact:** None — all migrated icons remain `24dp x 24dp`, so layout geometry is identical across compact, medium, and expanded window sizes.
