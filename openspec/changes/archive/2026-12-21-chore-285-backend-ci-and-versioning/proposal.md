# Proposal

Originating issue: `#285` (`ci: build, test and static analysis for the backend module`, part of `#273` `epic: backend service scaffolding`; unblocked by `#284`).

## Why

Now that `:backend` exists in the monorepo (`#284`), `.github/workflows/ci.yml` still runs only Android jobs on every commit — it does not build, test, or run detekt/coverage for `:backend`, and every backend-only PR triggers expensive Android builds and emulators. At the same time, `release-please-config.json` watches the entire repository root `.`, which would let backend `feat:`/`fix:` commits bump the Android app's `version.txt` and pollute `CHANGELOG.md`.

## What Changes

- Add path-based change classification inside `check-context` in `.github/workflows/ci.yml` (backed by a testable shell script `scripts/ci/classify-changed-paths.sh`) outputting `run-android` and `run-backend` flags:
  - Backend-only changes run only backend CI jobs and skip Android jobs.
  - Android-only changes run only Android CI jobs (scoping Android static analysis to `:app` and `:benchmark`) and skip backend jobs.
  - Shared build/catalog/lint/workflow changes (and any unclassified root files, `workflow_dispatch`, or unavailable diff bases) safely trigger **both** Android and backend jobs.
  - Pure documentation/OpenSpec/metadata changes skip heavy build/test jobs while still completing `✅ CI Status`.
- Add a blocking `⚙️ Backend CI` job (`backend-check`) on **JDK 25** running `:backend:ktlintCheck`, `:backend:detekt` (with a zero-baseline guard ensuring `backend/detekt-baseline.xml` does not exist), `:backend:build`, and Kover coverage reporting + threshold verification, gated by `✅ CI Status`.
- Apply the Kover Gradle plugin to `backend/build.gradle.kts` with **80% line / 70% branch** blocking thresholds (matching `:app`), extracting the thin Netty `main()` entrypoint into `Main.kt` so only `MainKt` is excluded while `resolvePort` and `Application.module` remain measured.
- Record the decoupled versioning decision (Android app SemVer via `release-please`; backend continuously deployed by git SHA / OCI digest; OpenAPI `info.version` manually versioned in spec PRs) in `docs/agents/BACKEND.md` and add `"exclude-paths"` (`backend`, `docker-compose.yml`, `docs`, `openspec`, `api`) to `release-please-config.json` so backend commits never bump `version.txt` or appear in `CHANGELOG.md`.

### Non-Goals

- PostgreSQL, Flyway migrations, or Testcontainers setup (`#286`).
- Container image build, Artifact Registry push, or Cloud Run staging deploy workflow (`#288`).
- Modifying GitHub repository ruleset `protect-main` settings (skipped jobs within the same workflow satisfy existing required checks, and `✅ CI Status` enforces every job that was selected to run).

## Capabilities

### New Capabilities

- `backend-ci-pipeline`: Path-filtered monorepo CI gating for `:backend` and `:app`, blocking backend build/test/ktlint/zero-baseline-detekt/Kover quality gates, and decoupled backend continuous-deployment versioning excluded from Android `release-please` releases.

### Modified Capabilities

<!-- None: no existing capability requirements change. -->

## Impact

- **CI workflow & scripts:** `.github/workflows/ci.yml` and new `scripts/ci/classify-changed-paths.sh` (+ verification test script).
- **Backend Gradle & entrypoint:** `backend/build.gradle.kts` (Kover plugin, exclusions, 80%/70% verify bounds, `mainClass = MainKt`), new `backend/src/main/kotlin/com/mandrecode/tempo/backend/Main.kt`, and `Application.kt` (retaining `resolvePort` and `Application.module`).
- **Release management:** `release-please-config.json`.
- **Documentation:** `docs/agents/BACKEND.md` and `AGENTS.md` (recording Kover commands, CI path filtering, and versioning decision).
