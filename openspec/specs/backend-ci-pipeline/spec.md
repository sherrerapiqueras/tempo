# backend-ci-pipeline Specification

## Purpose

Provides isolated, path-filtered continuous integration gates for the `:backend` module with blocking build, test, formatting, zero-baseline static analysis, and coverage verification, while decoupling continuously deployed backend changes from Android app releases and changelog generation.

## Requirements

### Requirement: Blocking backend CI quality gates
The CI pipeline SHALL run a blocking backend verification job on JDK 25 that executes backend formatting checks, zero-baseline static analysis, compilation, unit tests, and coverage threshold verification, and fails the repository CI status gate whenever any check fails.

#### Scenario: Backend build, test, lint, and detekt succeed
- **WHEN** a pull request or push modifies backend sources and all backend checks pass
- **THEN** the backend CI job completes `:backend:ktlintCheck`, `:backend:detekt` (with no baseline file present), `:backend:build`, and `:backend:koverVerify`, and `✅ CI Status` succeeds

#### Scenario: Backend static analysis baseline file is introduced
- **WHEN** a commit adds `backend/detekt-baseline.xml`
- **THEN** the backend CI job fails with an error enforcing the zero-baseline policy and blocks merge via `✅ CI Status`

### Requirement: Path-filtered isolation between Android and backend CI
The CI pipeline SHALL classify changed paths so Android-only changes skip backend jobs, backend-only changes skip Android jobs, shared build/workflow/contract changes run both, and docs-only changes skip heavy builds while keeping `✅ CI Status` green. Backend-only paths exclude `api/**` and `contract-test-support/**`, which SHALL be classified as shared so contract edits verify both `:backend` and `:app`.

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
- **WHEN** a change modifies shared build, configuration, contract, or validator files (`api/**`, `contract-test-support/**`, `gradle/**`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `.editorconfig`, `.github/workflows/ci.yml`, `scripts/ci/classify-changed-paths.sh`), modifies an unclassified root file, runs via `workflow_dispatch`, or cannot resolve a git diff base
- **THEN** `check-context` sets both `run-android=true` and `run-backend=true`, and `✅ CI Status` requires both Android and backend jobs to succeed

#### Scenario: Documentation-only change skips heavy build jobs
- **WHEN** a change modifies only documentation, markdown, OpenSpec, or release-metadata files
- **THEN** `check-context` sets `run-android=false` and `run-backend=false`, both Android and backend build jobs are skipped, and `✅ CI Status` succeeds

### Requirement: Path-filtered isolation for OpenTofu infrastructure changes
The CI path classifier SHALL classify `infra/**` and `.github/workflows/infra.yml` so infrastructure-only changes skip Android CI and Gradle backend CI, while `.github/workflows/infra.yml` independently validates OpenTofu formatting, config validity, and same-repo plans.

#### Scenario: Infrastructure-only change skips Android and Gradle backend CI
- **WHEN** a pull request modifies only files under `infra/` or `.github/workflows/infra.yml`
- **THEN** `scripts/ci/classify-changed-paths.sh` outputs `run-android=false` and `run-backend=false`, `✅ CI Status` succeeds without running Gradle builds, and `.github/workflows/infra.yml` runs `tofu fmt -check` and `tofu validate`

#### Scenario: Mixed infrastructure and backend change triggers backend CI
- **WHEN** a pull request modifies files under both `infra/` and `backend/`
- **THEN** `scripts/ci/classify-changed-paths.sh` outputs `run-android=false` and `run-backend=true` so both OpenTofu checks and backend Gradle CI execute

#### Scenario: Fork PR skips cloud plan credentials
- **WHEN** a pull request from a fork modifies files under `infra/`
- **THEN** `.github/workflows/infra.yml` runs `tofu fmt -check` and `tofu validate` with `-backend=false` and skips the WIF-authenticated `tofu plan` job

### Requirement: Backend coverage thresholds
The `:backend` module SHALL measure Kotlin line and branch coverage via Kover and enforce minimum blocking thresholds of 80% line coverage and 70% branch coverage, excluding only the thin server entrypoint.

#### Scenario: Backend coverage meets thresholds
- **WHEN** `./gradlew :backend:koverVerify` runs against backend code with at least 80% line coverage and 70% branch coverage
- **THEN** `:backend:koverVerify` succeeds and CI publishes the backend coverage summary and HTML/XML reports

#### Scenario: Backend coverage falls below thresholds
- **WHEN** backend line coverage drops below 80% or branch coverage drops below 70%
- **THEN** `:backend:koverVerify` fails and blocks merge in CI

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

### Requirement: Blocking OpenAPI 3.1 contract validation in backend CI
The `⚙️ Backend CI` job SHALL validate `api/openapi.yaml` against `api/redocly.yaml` using a pinned `@redocly/cli` version and fail CI (blocking merge via `✅ CI Status`) on any OpenAPI syntax, reference, or lint error.

#### Scenario: Invalid OpenAPI contract fails backend CI
- **WHEN** a pull request modifies `api/openapi.yaml` with an unresolved `$ref`, duplicate `operationId`, or schema error
- **THEN** the `Validate OpenAPI contract` step in `⚙️ Backend CI` fails and blocks merge via `✅ CI Status`

### Requirement: Contract test execution in normal CI without deployed environments
Normal CI runs SHALL execute Redocly OpenAPI linting, shared contract-validator checks (`:contract-test-support` formatting, static analysis, and unit tests), server contract tests (`:backend`), and client contract tests (`:app`) using in-process mocks and test hosts without requiring any deployed environment.

#### Scenario: Spec edit triggers both server and client contract verification in CI
- **WHEN** a pull request modifies `api/openapi.yaml`
- **THEN** `check-context` sets `run-android=true` and `run-backend=true`, Redocly lint, `:contract-test-support` tests, `:backend` server contract tests, and `:app` client contract tests all run against the modified spec without a deployed server, and `✅ CI Status` blocks merge if any check fails
