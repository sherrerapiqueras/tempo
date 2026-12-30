# backend-ci-pipeline Delta Specification

## MODIFIED Requirements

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

## ADDED Requirements

### Requirement: Contract test execution in normal CI without deployed environments
Normal CI runs SHALL execute Redocly OpenAPI linting, shared contract-validator checks (`:contract-test-support` formatting, static analysis, and unit tests), server contract tests (`:backend`), and client contract tests (`:app`) using in-process mocks and test hosts without requiring any deployed environment.

#### Scenario: Spec edit triggers both server and client contract verification in CI
- **WHEN** a pull request modifies `api/openapi.yaml`
- **THEN** `check-context` sets `run-android=true` and `run-backend=true`, Redocly lint, `:contract-test-support` tests, `:backend` server contract tests, and `:app` client contract tests all run against the modified spec without a deployed server, and `✅ CI Status` blocks merge if any check fails
