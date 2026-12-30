# Design: Semantic Hybrid Vector Drawable Migration (`#698`)

## Style Decision: Semantic Hybrid (`Material Symbols Rounded`)

All in-app icons share one rounded family (**Material Symbols Rounded**, `960x960` viewport, `24dp`, `?android:attr/colorControlNormal` tint, `@android:color/white` fillColor), and `FILL` distinguishes UI chrome from entities/states:

| Role | Style | Drawables |
|:---|:---|:---|
| UI chrome, Settings, Cloud Account, secondary actions & metadata | Outlined Rounded (`fill=0`, `default`) | `ic_beach_access`, `ic_calendar`, `ic_calendar_add_on`, `ic_cloud`, `ic_content_copy`, `ic_dark_mode`, `ic_description`, `ic_event`, `ic_feedback`, `ic_image`, `ic_info`, `ic_light_mode`, `ic_notifications`, `ic_picture_as_pdf`, `ic_settings`, `ic_shield`, `ic_smartphone`, `ic_timer`, `ic_verified_user` |
| Shared `TempoIcon` filled counterparts | Filled Rounded (`fill=1`) | `ic_calendar_filled`, `ic_event_filled`, `ic_notifications_filled` (new), `ic_shield_filled` (new), `ic_timer_filled` (new) |
| All other `TempoIcon` (habits/categories), onboarding heroes, active/selected states, alerts, editor/playback actions | Filled Rounded (`fill=1`) | Remaining `TempoIcon` drawables (incl. `ic_palette_outlined` keeping persisted key `"palette_outlined"`), `ic_palette`, `ic_check_circle`, `ic_warning`, `ic_star`, `ic_flag`, etc. |
| Pure-stroke icons | Rounded (identical in `fill=0` & `fill=1`) | `ic_arrow_back` (`autoMirrored="true"`), `ic_chevron_right` (`autoMirrored="true"`), `ic_expand_less`, `ic_expand_more`, `ic_add`, `ic_close`, `ic_remove`, `ic_check`, `ic_attach_file`, `ic_checklist`, `ic_code`, `ic_sync`, `ic_refresh`, `ic_repeat`, etc. |
| Stateful navigation outlined exceptions | Outlined Rounded | `ic_focus_outlined`, `ic_routine_outlined`, `ic_tasks_outlined` (paired with filled `ic_focus`, `ic_routine`, `ic_tasks`) |
| Custom / widget / launcher drawables | Retained unchanged | `ic_launcher_foreground`, `ic_add_task_widget_preview`, `widget_card_*`, `widget_check_*`, `widget_flag_*` |

## Shared Icon Wiring (`TempoIcon.kt`)

Five icons appear both as UI chrome/metadata and as `TempoIcon` picker entries. Keeping their base drawable outlined and wiring `TempoIcon` to `*_filled` preserves visual calm in Settings/metadata while keeping all 72 picker icons consistently filled:

- `TempoIcon.CALENDAR` → `R.drawable.ic_calendar_filled`
- `TempoIcon.EVENT` → `R.drawable.ic_event_filled`
- `TempoIcon.TIMER` → `R.drawable.ic_timer_filled`
- `TempoIcon.REMIND` → `R.drawable.ic_notifications_filled`
- `TempoIcon.SHIELD` → `R.drawable.ic_shield_filled`

No `iconName` strings change, so persisted Room records remain fully compatible.

## SVG → Android VectorDrawable Conversion Invariants

1. **Y-axis translation:** Google Material Symbols SVGs use `viewBox="0 -960 960 960"`. Absolute Y coordinates shift by `+960`; relative deltas remain unchanged.
2. **Initial lowercase `m` rule:** Per SVG spec, an initial lowercase `m` specifies an absolute move-to point; its Y coordinate shifts by `+960` (emitted as `M`), while subsequent pairs in that command stay relative deltas.
3. **Curve expansion & verification:** `T`/`t` and `S`/`s` expand to explicit `Q`/`C` commands and every written XML is re-parsed and checked for Hausdorff distance `<= 0.1` against the Google CDN source SVG plus `[0, 960]` bounding box.
4. **Adaptive layout impact:** None — all icons remain `24dp x 24dp`, identical across compact, medium, and expanded widths.
