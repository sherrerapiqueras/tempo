# backend-ci-pipeline Delta Specification

## MODIFIED Requirements

### Requirement: Path-filtered isolation between Android and backend CI
The CI pipeline SHALL classify changed file paths so Android-only changes skip backend jobs, backend-only changes skip Android jobs, shared build/workflow/configuration changes run both, and documentation-only changes skip heavy build jobs while keeping `✅ CI Status` green. Backend-only paths SHALL include `backend/**`, `api/**`, `docker-compose*.yml`, `.dockerignore`, and `.github/workflows/deploy-backend.yml`.

#### Scenario: Backend-only change skips Android CI jobs
- **WHEN** a change modifies files exclusively under `backend/` (plus optional docs or OpenSpec files)
- **THEN** `check-context` sets `run-backend=true` and `run-android=false`, Android jobs are skipped, the backend CI job runs, and `✅ CI Status` reflects the backend job outcome

#### Scenario: Backend container or deploy workflow change skips Android CI jobs
- **WHEN** a change modifies `.dockerignore`, `backend/Dockerfile`, or `.github/workflows/deploy-backend.yml` (alone or alongside other backend/docs files)
- **THEN** `check-context` sets `run-backend=true` and `run-android=false`, Android jobs are skipped, the backend CI job runs, and `✅ CI Status` reflects the backend job outcome

#### Scenario: Android-only change skips backend CI jobs
- **WHEN** a change modifies files exclusively under `app/`, `benchmark/`, root `detekt.yml`, `version.txt`, `distribution/`, or Android-only scripts
- **THEN** `check-context` sets `run-android=true` and `run-backend=false`, the backend CI job is skipped, Android jobs run (scoping static analysis to Android modules), and `✅ CI Status` reflects the Android jobs

#### Scenario: Shared or unclassified file change triggers both halves
- **WHEN** a change modifies shared build or configuration files (`gradle/**`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `.editorconfig`, `.github/workflows/ci.yml`, `scripts/ci/classify-changed-paths.sh`), modifies an unclassified root file, runs via `workflow_dispatch`, or cannot resolve a git diff base
- **THEN** `check-context` sets both `run-android=true` and `run-backend=true`, and `✅ CI Status` requires both Android and backend jobs to succeed

#### Scenario: Documentation-only change skips heavy build jobs
- **WHEN** a change modifies only documentation, markdown, OpenSpec, or release-metadata files
- **THEN** `check-context` sets `run-android=false` and `run-backend=false`, both Android and backend build jobs are skipped, and `✅ CI Status` succeeds

### Requirement: Decoupled backend versioning and Android changelog isolation
The repository SHALL treat `:backend` as an unversioned continuously deployed service (identified by git SHA and container digest) while excluding backend paths (including `.dockerignore` and `.github/workflows/deploy-backend.yml`) from Android `release-please` release detection so backend-only commits never bump `version.txt` or appear in `CHANGELOG.md`.

#### Scenario: Backend-only feature commit merges to main
- **WHEN** a commit touching only `backend/` (and optional `docs/`, `openspec/`, `docker-compose.yml`, or `api/` paths) merges to `main`
- **THEN** `release-please-config.json`'s `exclude-paths` causes `release-please` to ignore the commit, leaving `version.txt` and `CHANGELOG.md` unchanged

#### Scenario: Backend container or deploy pipeline commit merges to main
- **WHEN** a commit touching only `backend/`, `.dockerignore`, `.github/workflows/deploy-backend.yml`, `docs/`, or `openspec/` merges to `main`
- **THEN** `release-please-config.json`'s `exclude-paths` causes `release-please` to ignore the commit, leaving `version.txt` and `CHANGELOG.md` unchanged

#### Scenario: Android or cross-stack feature commit merges to main
- **WHEN** a commit modifies files under `app/` (alone or alongside `backend/`)
- **THEN** `release-please` processes the commit normally for the Android release and changelog
