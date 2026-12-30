# Tasks

## 1. Proposal & Migration

- [x] 1.1 Validate OpenSpec change artifacts with `openspec validate chore-698-migrate-sharp-drawables-to-rounded-icons`
- [x] 1.2 Audit all 140 XML drawables and migrate sharp / legacy `24x24` / `materialsymbolsoutlined` glyphs (plus unify `ic_warning.xml` viewport) to **Material Symbols Rounded** (`960x960` viewport, `24dp`, `?android:attr/colorControlNormal` tint, `@android:color/white` fillColor, `autoMirrored="true"` on `ic_arrow_back.xml` and `ic_chevron_right.xml`)
- [x] 1.3 Apply Semantic Hybrid fill: 19 UI-chrome/Settings/metadata drawables set to Outlined Rounded (`fill=0`), 3 new `*_filled` counterparts added (`ic_notifications_filled`, `ic_shield_filled`, `ic_timer_filled`), and all 5 shared `TempoIcon` entries wired to `*_filled` in `TempoIcon.kt`
- [x] 1.4 Verify migrated drawables geometrically (Hausdorff distance `<= 0.1` against CDN, bounds in `[0, 960]`) and visually via contact sheet PNGs

## 2. Guidelines, Regression Guard & Screenshots

- [x] 2.1 Document the Semantic Hybrid **Material Symbols Rounded** standard in `docs/agents/UI_UX.md`
- [x] 2.2 Add `VectorDrawableAuditTest.kt` enforcing `24dp`, `960x960` viewport, tint, fillColor, curved commands, RTL mirroring, stateful nav pairs, and shared `*_filled` `TempoIcon` wiring
- [x] 2.3 Keep `app/src/screenshotTestDebug/reference/` aligned with `main` (zero real pixel diffs across all 30 previews once `ic_calendar_add_on.xml` stays outlined rounded)

## 3. Quality Gates & Review

- [x] 3.1 Run `./gradlew ktlintFormat` and `./gradlew :app:ktlintCheck :benchmark:ktlintCheck :app:detekt :app:lintDebug :app:testDebugUnitTest :app:koverVerifyDebug` and verify `app/detekt-baseline.xml` remains unchanged at 155 entries
- [x] 3.2 Complete review loop across `chore/698-migrate-rounded-material-icons` and `openspec validate --specs` (zero warnings on `spec/vector-icon-style`)

## Workflow follow-up

- Sync `specs/vector-icon-style/spec.md` into `openspec/specs/vector-icon-style/spec.md`, archive the change to `openspec/changes/archive/2026-12-30-chore-698-migrate-sharp-drawables-to-rounded-icons/`, and verify `openspec validate --specs` passes.
- Push `chore/698-migrate-rounded-material-icons` to PR `#704` targeting `main` (`Closes #698`) and verify all CI checks pass.
