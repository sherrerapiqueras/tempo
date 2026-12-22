# Change Proposal: Container Image, Testing Environment & Deploy Pipeline

- **GitHub Issue:** #288 (Part of Epic #273)
- **Depends on:** #280 (`docs/design/backend-hosting.md`), #284 (`:backend` module), #285 (backend CI & release decoupling), #286 (PostgreSQL + Flyway + RLS), #287 (config, logging, probes, RFC 9457 error contract)

## Why

`:backend` now compiles, runs migrations and RLS-enforced persistence against PostgreSQL 17, and exposes validated config, structured logging, health probes, and RFC 9457 error responses — but it has no OCI container packaging, no pre-deploy migration runner separate from Ktor runtime startup, no automated CI/CD pipeline to build and deploy to testing, and no operations runbook for GCP/Neon bootstrap, production promotion, cold-start measurement, or rollback.

Delivering these pieces unblocks continuous testing deployments on merge to `main` (following the Cloud Run `europe-west1` + Neon `eu-central-1` architecture locked in #280) while catching container build regressions immediately in CI even before live GCP/Neon projects are provisioned.

## What Changes

1. **Layered multi-stage OCI container image (`backend/Dockerfile`) and root `.dockerignore`:**
   - Multi-stage build using `eclipse-temurin:25-jdk` (builder) and `eclipse-temurin:25-jre` (minimal non-root `tempo` runtime exposing port `8080`).
   - Splits third-party dependency jars and the Tempo `backend*.jar` into separate `COPY` layers so dependency layers stay cached across application code edits.
   - Root `.dockerignore` keeps Android modules, docs, and local artifacts out of the Docker build context.
2. **Pre-deploy Flyway migration CLI entrypoint (`backend/src/main/kotlin/com/mandrecode/tempo/backend/core/db/MigrateMain.kt`):**
   - Adds a thin `MigrateMain.kt` CLI entrypoint (excluded from Kover alongside `MainKt`) backed by a Kover-measured, unit-tested `MigrationCli.runMigrations(env)` helper.
   - Reads `DATABASE_MIGRATION_URL` (Neon direct unpooled connection) and `TEMPO_ENV`, runs `#286`'s `DatabaseMigrator` (never `clean`, fail-fast on missing/invalid URL, secret-redacted logs/errors), and exits cleanly with `0` or non-zero status.
   - Ensures testing/production Ktor runtime containers only ever receive restricted pooled `DATABASE_URL` (`tempo_app` `NOBYPASSRLS`) and never auto-migrate at container startup.
3. **CI/CD container build & testing deploy workflow (`.github/workflows/deploy-backend.yml`) + CI path/release rules:**
   - Triggers on `push` to `main` (for backend/build/container paths) and `workflow_dispatch`.
   - Always builds and validates the container image on Ubuntu CI so Dockerfile regressions fail fast even before GCP/Neon bootstrap.
   - When `vars.GCP_PROJECT_ID` and `vars.GCP_WIF_PROVIDER` are configured: authenticates via keyless GCP Workload Identity Federation (OIDC), pushes SHA-tagged and `testing` OCI images to `europe-west1` Artifact Registry, executes pre-deploy Flyway migrations via a Cloud Run Job (`DATABASE_MIGRATION_URL_TESTING` secret) **before** deploying the Cloud Run testing service (`europe-west1`, startup CPU boost, scale-to-zero, restricted pooled `DATABASE_URL_TESTING` secret), and verifies `GET /health/live` and `GET /health/ready`.
   - Updates `scripts/ci/classify-changed-paths.sh` (+ tests) and `release-please-config.json` so `.dockerignore` and `.github/workflows/deploy-backend.yml` classify as backend-only and never trigger Android releases.
4. **Operations, bootstrap, production path, rollback & cold-start runbook (`docs/operations/backend-deployment.md`):**
   - Step-by-step `gcloud` + Neon testing bootstrap guide (WIF, Artifact Registry, Secret Manager, least-privilege IAM, Cloud Run testing service & migration job, Neon `eu-central-1` roles/branch, GitHub variables/secrets table).
   - Explicit migration & deploy ordering rule (pre-deploy migrations + backwards-compatible expand/contract schema discipline).
   - Documented production deployment path (Neon Launch 7-day PITR, daily encrypted `pg_dump` to EU GCS, custom domain `api.<tempo-domain>`, manual/tag promotion).
   - Explicit rollback procedure (Cloud Run traffic shift + why expand/contract makes code-only rollback safe) and cold-start measurement protocol against Android `WorkManager`'s `>= 15s` timeout.
   - Cross-linked from `docs/agents/BACKEND.md` and `docs/README.md`.

## Capabilities

### New Capabilities
- `backend-deployment`: Layered OCI container packaging, dedicated pre-deploy Flyway migration CLI entrypoint, automated testing CI/CD pipeline (WIF + Artifact Registry + Cloud Run Job + Cloud Run Service + health verification), and testing/production/rollback/cold-start operations runbook.

### Modified Capabilities
- `backend-ci-pipeline`: Classify `.dockerignore` and `.github/workflows/deploy-backend.yml` as backend-only in CI path filtering and exclude them from Android `release-please` release detection.

## Non-Goals

- Provisioning live GCP projects, Neon databases, or running the live testing cold-start measurement and rollback drill in this PR (the maintainer has not provisioned GCP/Neon accounts yet; those manual verification tasks remain tracked and unchecked in `tasks.md` so this change stays active until completed).
- Cloud Monitoring metrics, log-based metrics, and alerting runbook (owned by #289).
- Backend business endpoints or OpenAPI sync schema changes (owned by #31 and Phase 3 issues).
- GraalVM native image compilation or a KMP shared module (explicitly out of scope for Tempo 2.0).

## Impact

- **Code:** `backend/Dockerfile`, `.dockerignore`, `backend/build.gradle.kts`, `backend/src/main/kotlin/com/mandrecode/tempo/backend/core/db/MigrateMain.kt`, `backend/src/test/kotlin/com/mandrecode/tempo/backend/core/db/MigrationCliTest.kt`.
- **CI/CD & Release:** `.github/workflows/deploy-backend.yml`, `scripts/ci/classify-changed-paths.sh`, `scripts/ci/test-classify-changed-paths.sh`, `release-please-config.json`.
- **Docs:** `docs/operations/backend-deployment.md`, `docs/agents/BACKEND.md`, `docs/README.md`.
