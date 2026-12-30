# Tasks

## 1. Proposal & Migration

- [x] 1.1 Validate OpenSpec change artifacts with `openspec validate chore-698-migrate-sharp-drawables-to-rounded-icons`
- [x] 1.2 Fetch and convert all 59 non-compliant drawables in `app/src/main/res/drawable/` to Google Material Symbols Rounded (`fill=1`, `960x960` viewport, `?android:attr/colorControlNormal` tint, `@android:color/white` fillColor, `autoMirrored="true"` on `ic_arrow_back.xml` and `ic_chevron_right.xml`) and verify all 59 files parse cleanly
- [x] 1.3 Run automated geometric verification (Hausdorff distance `<= 0.1` against CDN and `[0, 960]` bounds check) and visually inspect the rendered contact sheet PNG of all 59 migrated icons

## 2. Regression Guard & Screenshot Tests

- [x] 2.1 Add `app/src/test/java/com/mandrecode/tempo/core/ui/theme/VectorDrawableAuditTest.kt` enforcing the `24dp` / tint / fillColor / curved-path / RTL-mirroring / stateful-pair invariants and verify it passes via `./gradlew :app:testDebugUnitTest --tests "com.mandrecode.tempo.core.ui.theme.VectorDrawableAuditTest"`
- [x] 2.2 Run `./gradlew validateDebugScreenshotTest`, inspect diffs, regenerate affected references with `./gradlew updateDebugScreenshotTest`, revert any anti-aliasing-only unrelated PNGs, and visually review every updated reference

## 3. Quality Gates & Review

- [x] 3.1 Run `./gradlew ktlintFormat` and `./gradlew :app:ktlintCheck :benchmark:ktlintCheck :app:detekt :app:lintDebug :app:testDebugUnitTest :app:koverVerifyDebug` and verify `app/detekt-baseline.xml` remains unchanged at 155 entries
- [x] 3.2 Complete manual diff review (`git status` and `git diff main`) ensuring no unintended modifications outside scope

## Workflow follow-up

- Sync `specs/vector-icon-style/spec.md` into `openspec/specs/vector-icon-style/spec.md`, archive the change to `openspec/changes/archive/2026-12-30-chore-698-migrate-sharp-drawables-to-rounded-icons/`, and verify `openspec validate --specs` passes.
- Commit, push branch `chore/698-migrate-rounded-material-icons`, open a PR targeting `main` with `Closes #698`, and verify CI checks (including Linux `validateDebugScreenshotTest`).
