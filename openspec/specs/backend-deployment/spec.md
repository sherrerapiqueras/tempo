# backend-deployment Specification

## Purpose

Defines Tempo's layered JDK 25 container packaging, dedicated pre-deploy Flyway migration CLI, automated Cloud Run testing deployment workflow with strict migration ordering, and operational deployment, rollback, and cold-start runbook.

## Requirements

### Requirement: Layered multi-stage OCI container image for backend
The repository SHALL provide a multi-stage `backend/Dockerfile` and root `.dockerignore` that build `:backend` on `eclipse-temurin:25-jdk` via `./gradlew :backend:installDist --no-daemon` and package a minimal non-root `eclipse-temurin:25-jre` runtime image exposing port `8080`, splitting third-party dependency jars and the Tempo application jar into separate `COPY` layers so dependency layers cache across application code changes.

#### Scenario: Application-only code change reuses cached dependency layer
- **WHEN** only Kotlin source files under `backend/src/` change and the container image is rebuilt from the repository root using `backend/Dockerfile`
- **THEN** `.dockerignore` excludes Android and documentation directories, third-party jars in `/app/lib/` come from a dedicated cached layer separate from `backend*.jar`, and the runtime container runs as non-root user `tempo` on port `8080`

#### Scenario: Container supports both runtime server and migration CLI execution
- **WHEN** the built container runs with its default `CMD`
- **THEN** it launches `com.mandrecode.tempo.backend.MainKt` directly under `java` with container-aware heap limits (`-XX:MaxRAMPercentage=75.0`)
- **AND WHEN** the built container runs with `CMD` overridden to `com.mandrecode.tempo.backend.core.db.MigrateMainKt`
- **THEN** it executes the pre-deploy Flyway migration CLI using the same classpath and exits upon completion

### Requirement: Dedicated pre-deploy Flyway migration CLI entrypoint
The `:backend` module SHALL provide `MigrateMain.kt` (excluded from Kover alongside `MainKt`) backed by a unit-tested `MigrationCli.runMigrations(env)` helper (measured by Kover) that reads `DATABASE_MIGRATION_URL` and `TEMPO_ENV`, runs Flyway migrations via `DatabaseMigrator` without ever enabling `clean`, fails fast on missing or invalid configuration without leaking secrets, and never runs migrations inside the testing/production Ktor runtime startup.

#### Scenario: Pre-deploy migration succeeds with direct unpooled JDBC URL
- **WHEN** `MigrationCli.runMigrations` is invoked with `TEMPO_ENV=testing` and a valid `DATABASE_MIGRATION_URL` starting with `jdbc:postgresql:`
- **THEN** it executes `DatabaseMigrator.migrate` with the parsed `MigrationConfig`, logs only redacted connection details, and returns the `MigrationSummary`

#### Scenario: Pre-deploy migration fails fast when URL is missing or invalid
- **WHEN** `MigrationCli.runMigrations` is invoked with a missing/blank `DATABASE_MIGRATION_URL` (and no `DATABASE_MIGRATOR_URL` fallback) or a non-PostgreSQL JDBC URL
- **THEN** it throws `IllegalArgumentException` without echoing secret credentials, and `MigrateMainKt` exits with non-zero status

#### Scenario: Testing and production Ktor runtime never receives migration credentials or runs startup migrations
- **WHEN** the backend service runs on Cloud Run in `testing` or `production`
- **THEN** the runtime container receives only the restricted pooled `DATABASE_URL` (`tempo_app` `NOBYPASSRLS`) and never auto-applies Flyway migrations at startup

### Requirement: Automated CI/CD container build and testing deployment workflow
The repository SHALL provide `.github/workflows/deploy-backend.yml` triggered on `push` to `main` (backend/build/container paths) and `workflow_dispatch`. It SHALL always build and validate `backend/Dockerfile`, skip live deployment when GCP Workload Identity variables are unset, and when configured push images to `europe-west1` Artifact Registry, execute pre-deploy Flyway migrations before deploying Cloud Run testing, and verify `/health/live` and `/health/ready`.

#### Scenario: Container image is validated before GCP/Neon bootstrap is configured
- **WHEN** `.github/workflows/deploy-backend.yml` runs on a repository where `vars.GCP_PROJECT_ID` or `vars.GCP_WIF_PROVIDER` is not configured
- **THEN** the workflow builds the layered container image from `backend/Dockerfile` to catch Dockerfile regressions and cleanly skips live GCP authentication, Artifact Registry push, migration job execution, and Cloud Run deployment

#### Scenario: Testing deployment enforces pre-deploy migration ordering and health verification
- **WHEN** `.github/workflows/deploy-backend.yml` runs with GCP Workload Identity Federation variables configured
- **THEN** it authenticates via OIDC (no static JSON keys), pushes immutable `sha-<short>` and `testing` images to `europe-west1` Artifact Registry, updates and executes the Cloud Run migration job (`MigrateMainKt` with `DATABASE_MIGRATION_URL_TESTING`) and waits for it to succeed **before** deploying the Cloud Run testing service revision (`DATABASE_URL_TESTING`, `--cpu-boost`, `--min-instances=0`), and then verifies `200 OK` from both `GET /health/live` and `GET /health/ready`

### Requirement: Operations, bootstrap, production path, rollback, and cold-start runbook
The repository SHALL document the backend operational lifecycle in `docs/operations/backend-deployment.md` (linked from `docs/agents/BACKEND.md` and `docs/README.md`), covering GCP/Neon testing bootstrap, secret/variable inventory, pre-deploy migration and expand/contract rules, production promotion, rollback, and cold-start measurement.

#### Scenario: Maintainer bootstraps testing and executes rollback or cold-start measurement
- **WHEN** a maintainer follows `docs/operations/backend-deployment.md`
- **THEN** they have copy-pasteable `gcloud` and Neon setup commands with least-privilege IAM roles, clear migration ordering and expand/contract rules, a documented production promotion path, a step-by-step rollback procedure, and a reproducible cold-start measurement protocol
