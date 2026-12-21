# Design

See [`proposal.md`](proposal.md) for motivation and scope, and [`specs/backend-ci-pipeline/spec.md`](specs/backend-ci-pipeline/spec.md) for externally observable requirements.

## Context

- `:backend` (`#284`) is now on `main` targeting JDK 25 LTS with Netty, JUnit Jupiter, plain-JVM `ktlint`, and zero-baseline `detekt`.
- `.github/workflows/ci.yml` currently runs 7 Android jobs on every non-release-please PR and push to `main`, aggregated by `ci-status` (`✅ CI Status`), followed by `release-please` on push to `main`.
- The `protect-main` GitHub ruleset requires `✅ CI Status` plus individual Android job contexts (`📐 Static Analysis`, `📱 Instrumented Tests`, `🗃️ Schema Check`, `🤖 Android Lint`, `🧪 Unit Tests`). GitHub rulesets treat jobs skipped via job-level `if:` inside the active workflow as passing (already proven by `release-please` PRs using `skip-checks == 'true'`).
- `release-please-config.json` currently defines a single package at `"."` without `exclude-paths`.

## Goals / Non-Goals

**Goals:**
- Run a single blocking `⚙️ Backend CI` (`backend-check`) job on JDK 25 covering `ktlintCheck`, zero-baseline `detekt`, `build` (compile + tests + package), and Kover 80%/70% coverage verification + summary/artifact uploads.
- Implement conservative, unit-tested path classification inside `check-context` so Android and backend jobs never trigger each other unnecessarily and shared/unknown files never silently skip CI.
- Keep `✅ CI Status` as the authoritative merge gate enforcing every job that was selected to run.
- Prevent backend commits from bumping `version.txt` or appearing in `CHANGELOG.md` via `release-please-config.json` `exclude-paths`.

**Non-Goals:**
- Separate `ci-android.yml` / `ci-backend.yml` workflow files (workflow-level `paths:` filters hang branch-protection required checks when a workflow doesn't run).
- Container image building/pushing (`#288`) or Testcontainers Postgres services (`#286`).

## Decisions

### 1. Single `ci.yml` with Conservative Path Classifier Script (`scripts/ci/classify-changed-paths.sh`)

**Decision:** Keep a single `.github/workflows/ci.yml` where `check-context` checks out git history (`fetch-depth: 0`), resolves the changed file list (`git diff --name-only` against PR base SHA or `push` `before..sha`), and delegates classification to `scripts/ci/classify-changed-paths.sh`.

Classification rules (evaluated per changed path):
- **Backend-only paths** → `run-backend=true`:
  - `backend/*`, `docker-compose.yml`, `docker-compose.*.yml`, `api/*`
- **Android-only paths** → `run-android=true`:
  - `app/*`, `benchmark/*`, `version.txt`, `distribution/*`, `scripts/ci/run-instrumented-tests.sh`, and non-CI Android helper scripts under `scripts/*` (excluding `scripts/ci/classify-changed-paths.sh` and `scripts/ci/test-classify-changed-paths.sh`)
- **Docs / metadata-only paths** → trigger neither:
  - `docs/*`, `openspec/*`, `*.md`, `**/*.md`, `LICENSE`, `.gitignore`, `.agents/*`, `.claude/*`, `release-please-config.json`, `.release-please-manifest.json`, `.github/dependabot.yml`, `.github/ISSUE_TEMPLATE/*`, `.github/workflows/publish.yml`
- **Everything else (shared build/config + unknown root files)** → trigger **BOTH** `run-android=true` and `run-backend=true`:
  - Explicitly covers `gradle/*`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `gradlew`, `gradlew.bat`, `detekt.yml`, `.editorconfig`, `.github/workflows/ci.yml`, `scripts/ci/classify-changed-paths.sh`, `scripts/ci/test-classify-changed-paths.sh`, and any future unclassified root file.
- **Safety fallbacks:** On `workflow_dispatch`, or when the git base SHA is all-zeros/missing in `push` (e.g. initial push or force-push), force `run-android=true` and `run-backend=true`.
- **`skip-checks == true` (release-please PRs/merge commits):** Forces `run-android=false` and `run-backend=false`, preserving existing release-please fast-path behavior.

Also scope Android `static-analysis`'s ktlint command from `./gradlew ktlintCheck` to `./gradlew :app:ktlintCheck :benchmark:ktlintCheck --scan`, while `backend-check` runs `./gradlew :backend:ktlintCheck --scan`.

**Alternatives considered:**
- *Separate workflow files with `on.pull_request.paths`:* Rejected — `protect-main` required checks stay permanently "Expected — Waiting for status to be reported" when a separate workflow does not trigger.
- *Third-party `dorny/paths-filter` action with an allowlist of shared files:* Rejected — an allowlist silently skips CI if a new root config file is added later; a 60-line bash classifier with conservative fallback + automated shell tests has zero third-party action maintenance and cannot silently drop unknown root files.

### 2. `ci-status` Gating Semantics

**Decision:** Update `ci-status` (`✅ CI Status`) `needs` to include `backend-check`, and check each half strictly against its `check-context` output:
- When `run-android == 'true'`: `schema-check`, `android-lint`, `static-analysis`, `release-build`, `unit-test`, `screenshot-test` MUST be `success`, and `android-test` MUST be `success` (or `skipped` only if ever conditionalized).
- When `run-backend == 'true'`: `backend-check` MUST be `success`.
- When both are `false` (docs-only or release-please skip): `ci-status` logs the reason and exits `0`.

### 3. Backend Kover Coverage (80% Line / 70% Branch) & `Main.kt` Entrypoint Extraction

**Decision:**
- Apply `alias(libs.plugins.kover)` to `backend/build.gradle.kts` with `verify` bounds of `80%` `LINE` and `70%` `BRANCH` (matching `:app`).
- Move `fun main()` (5 lines of blocking `embeddedServer(Netty, ...).start(wait = true)` glue) into `backend/src/main/kotlin/com/mandrecode/tempo/backend/Main.kt`, updating `application { mainClass.set("com.mandrecode.tempo.backend.MainKt") }` and excluding only `"com.mandrecode.tempo.backend.MainKt"` in Kover.
- Keep `resolvePort()` and `Application.module()` in `Application.kt` so they remain 100% covered by Kover rather than excluded alongside `main()`.
- In `backend-check`, generate HTML/XML reports (`:backend:koverHtmlReport :backend:koverXmlReport`), run `:backend:koverVerify`, render a Markdown coverage table into `$GITHUB_STEP_SUMMARY`, and upload artifacts (`backend-kover-summary`, `backend-coverage-report`, `backend-test-results`, `backend-detekt-results`).

### 4. Decoupled Backend Versioning & `release-please-config.json`

**Decision:** Keep three decoupled tracks documented in `docs/agents/BACKEND.md`:
1. **Android app** — automated SemVer via `release-please` (`version.txt`, `CHANGELOG.md`).
2. **Backend service** — unversioned continuously deployed service identified by git SHA and OCI container digest.
3. **OpenAPI contract (`#31`)** — manually maintained `info.version` in spec PRs + `/v1` URL prefix.

Update `release-please-config.json` under `packages["."]` to add:
```json
"exclude-paths": [
  "backend",
  "docker-compose.yml",
  "docs",
  "openspec",
  "api"
]
```
Including `docs`, `openspec`, `docker-compose.yml`, and `api` alongside `backend` prevents a backend `feat:`/`fix:` commit that also updates `docs/agents/BACKEND.md` or archives an OpenSpec change from leaking into the Android app's `CHANGELOG.md` and `version.txt` (because `release-please` ignores a commit only when *all* its touched files fall under `exclude-paths`).

## Risks / Trade-offs

- **[`backend-check` on PRs touching `ci.yml`]** → Because `.github/workflows/ci.yml` is classified as shared, this PR (`#285`) will automatically trigger **both** Android and backend CI jobs on GitHub Actions, validating the entire pipeline live before merge.
- **[`fetch-depth: 0` in `check-context`]** → Slightly larger clone than shallow depth-1, but Tempo's repo history is small (~2 s checkout) and avoids `git diff` failures on multi-commit PRs or merge commits.
- **[Backend `feat:` PR that also edits `gradle/libs.versions.toml`]** → Because `gradle/libs.versions.toml` is shared with `:app` and not in `release-please`'s `exclude-paths`, a backend `feat:` commit touching `libs.versions.toml` would still be visible to `release-please`. Documented convention in `docs/agents/BACKEND.md`: put backend dependency bumps in `chore(#ID):` commits (hidden from app changelog) or separate from `feat:` commits when needed.
- **[`protect-main` individual Android required checks]** → Skipped Android jobs inside the same `CI` workflow resolve with conclusion `skipped`, which GitHub rulesets treat as passing. Documented in `docs/agents/BACKEND.md` that `✅ CI Status` is the complete cross-stack gate.
