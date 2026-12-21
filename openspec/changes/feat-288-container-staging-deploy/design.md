# Design: Container Image, Staging Environment & Deploy Pipeline (#288)

## Context

`docs/design/backend-hosting.md` (#280) locked in the hosting topology for Tempo 2.0:
- **Compute:** Google Cloud Run in `europe-west1` (Belgium, Tier 1 Always Free, scale-to-zero, startup CPU boost enabled)
- **Container Registry:** Google Artifact Registry in `europe-west1`
- **Database:** Neon Serverless PostgreSQL in `eu-central-1` (Frankfurt), with PgBouncer pooled connections for runtime queries (`tempo_app`, `NOBYPASSRLS`) and direct unpooled connections strictly for Flyway migrations (`tempo_migrator`)
- **CI Authentication:** Keyless GitHub Actions OIDC via GCP Workload Identity Federation (zero static JSON service account keys)

`:backend` currently builds via Gradle (`kotlin { jvmToolchain(25) }`, `application` plugin) and includes `DatabaseMigrator` (#286), `AppConfig`, `LogFormatEncoder`, and `/health/live` + `/health/ready` (#287), but lacks container packaging, a standalone migration CLI entrypoint, a staging deploy workflow, and an operational deployment runbook.

## Goals / Non-Goals

**Goals:**
- Produce a lean, reproducible, non-root JDK/JRE 25 OCI image with third-party dependency jars isolated in a cached layer separate from `backend*.jar`.
- Guarantee strict pre-deploy migration ordering and credential isolation: Ktor runtime containers never receive `DATABASE_MIGRATION_URL` and never run startup migrations outside `TEMPO_ENV=development`.
- Validate the container build automatically in GitHub Actions even before GCP/Neon infrastructure is provisioned, and deploy automatically to staging once repository variables are configured.
- Keep backend deploy/container changes isolated from Android CI and Android `release-please` releases.
- Provide a copy-pasteable runbook covering staging bootstrap, migration ordering, production promotion, rollback, and cold-start measurement.

**Non-Goals:**
- Live GCP/Neon account creation and live staging smoke/cold-start/rollback execution (tracked as unchecked manual tasks in `tasks.md` until the maintainer provisions GCP/Neon).
- Modifying `core/observability/BackendMetrics*` or observability runbooks (owned by #289).
- Modifying `Main.kt` or `AppDependencies.kt` (preserves clean stacking with #289).

## Decisions

### 1. Multi-stage `backend/Dockerfile` with split dependency/app layers & root `.dockerignore`
- **Builder stage (`eclipse-temurin:25-jdk`):** Copies `gradlew`, `gradle/wrapper/`, `gradle/libs.versions.toml`, `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, and `backend/build.gradle.kts` first, warms Gradle wrapper + `:backend` dependencies, then copies `backend/src` and runs `./gradlew :backend:installDist --no-daemon`.
- **Android exclusion:** Root `.dockerignore` excludes `app/`, `benchmark/`, `docs/`, `openspec/`, `distribution/`, etc. Because `app/build.gradle.kts` and `benchmark/build.gradle.kts` are omitted from the Docker context, AGP is never applied inside the JDK 25 builder container, so zero Android SDK is needed.
- **Layer splitting:** The builder splits `backend/build/install/backend/lib/*.jar` into `/opt/tempo/deps/` (all jars excluding `backend*.jar`) and `/opt/tempo/app/` (`backend*.jar`). The runtime stage copies `/opt/tempo/deps/` into `/app/lib/` in one `COPY` layer, followed by `/opt/tempo/app/` into `/app/lib/` in the final `COPY` layer.
- **Runtime stage (`eclipse-temurin:25-jre`):** Creates non-root system user `tempo` (UID/GID `10001`), exposes `8080`, sets `ENV PORT=8080`, uses exec-form `ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-XX:+UseCompactObjectHeaders", "-cp", "/app/lib/*"]` and `CMD ["com.mandrecode.tempo.backend.MainKt"]`.
  - PID 1 is `java` directly, so Cloud Run `SIGTERM` triggers JVM shutdown hooks cleanly.
  - Overriding `CMD` to `com.mandrecode.tempo.backend.core.db.MigrateMainKt` runs pre-deploy migrations from the exact same immutable container image without a separate migration Dockerfile.

### 2. Pre-deploy Flyway CLI (`MigrateMain.kt` + `MigrationCli`)
- **Structure for Kover coverage:** Top-level `fun main()` lives in `MigrateMain.kt` (`com.mandrecode.tempo.backend.core.db.MigrateMainKt`), which is excluded from Kover alongside `MainKt` in `backend/build.gradle.kts`. All parsing, validation, logging-format setup, pooler warning, and migration delegation live in `object MigrationCli` (`fun runMigrations(env, migrator)`), which compiles to `com.mandrecode.tempo.backend.core.db.MigrationCli` and remains fully measured by Kover.
- **Environment variables:**
  - `DATABASE_MIGRATION_URL` (primary, Neon direct unpooled JDBC URL; falls back to `DATABASE_MIGRATOR_URL` for local `#286` parity).
  - Optional `DATABASE_MIGRATION_USER` / `DATABASE_MIGRATION_PASSWORD` (falling back to `DATABASE_MIGRATOR_USER` / `DATABASE_MIGRATOR_PASSWORD`) when credentials are not embedded in the JDBC URL.
  - `TEMPO_ENV` (parsed via `DatabaseEnvironment.parse`; unset safely defaults to `PRODUCTION`).
  - `LOG_FORMAT` (optional `PRETTY`/`JSON`; defaults to `PRETTY` in `DEVELOPMENT` and `JSON` in `STAGING`/`PRODUCTION`).
- **Safety invariants:**
  - Delegates to `DatabaseMigrator.migrate(config)` which enforces `validateOnMigrate = true`, `baselineOnMigrate = false`, and `cleanDisabled = true` (never runs `clean`).
  - Fails fast on missing/blank URL or non-`jdbc:postgresql:` prefix without echoing credentials in exception messages.
  - Logs a clear warning if the migration URL targets a Neon `-pooler.` host (which can break Flyway advisory locks).
  - `MigrateMain.kt` catches `Throwable`, logs a redacted error message, and exits with status `1` (`exitProcess(1)`).

### 3. Pre-deploy Migration Execution via Cloud Run Job in `.github/workflows/deploy-backend.yml`
- **Why Cloud Run Job over running Flyway directly on GitHub Actions runners:**
  1. **EU data residency & secret containment:** `DATABASE_MIGRATION_URL_STAGING` stays strictly inside GCP Secret Manager (`europe-west1`) and never enters US-hosted GitHub Actions runners.
  2. **IAM role separation:** The migration Cloud Run Job (`tempo-backend-staging-migrate`) runs as a dedicated `tempo-backend-staging-migrator` service account with access only to `DATABASE_MIGRATION_URL_STAGING`, while the runtime Cloud Run Service (`tempo-backend-staging`) runs as `tempo-backend-staging-runtime` with access only to `DATABASE_URL_STAGING` (`tempo_app` `NOBYPASSRLS`).
  3. **Strict ordering:** The workflow updates and executes `gcloud run jobs execute tempo-backend-staging-migrate --region europe-west1 --wait` **before** running `gcloud run deploy tempo-backend-staging`. If Flyway fails, the workflow aborts immediately and the existing healthy Cloud Run revision continues serving 100% of traffic untouched.
- **Safe gating before bootstrap:**
  - Job `build-image` always runs on `push` to `main` (matching backend/build/container paths) and `workflow_dispatch`, building `backend/Dockerfile` with Docker Buildx + GHA layer cache so Dockerfile regressions fail fast immediately.
  - Job `deploy-staging` runs only when `vars.GCP_PROJECT_ID != '' && vars.GCP_WIF_PROVIDER != '' && vars.GCP_DEPLOY_SERVICE_ACCOUNT != ''`, authenticating via `google-github-actions/auth@v2` (WIF OIDC), pushing `sha-<short>` and `staging` tags to Artifact Registry, executing the migration job, deploying the Cloud Run revision with `--cpu-boost` and `--min-instances=0`, and asserting `200 OK` from both `GET /health/live` and `GET /health/ready`.

### 4. Migration Ordering & Expand/Contract Discipline
- **Ordering rule:** Always execute pre-deploy Flyway migrations **before** shifting traffic to the new Cloud Run revision.
- **Backwards-compatible expand/contract:** Because the previous Cloud Run revision continues serving requests while the migration runs (and may receive 100% traffic again on rollback), every migration deployed alongside new code MUST be backwards-compatible with the prior revision (additive tables/columns/nullable fields/indexes). Destructive drops or renames happen only in a later follow-up release after no running or rollback-candidate revision references the old column/table.

### 5. CI Path Classifier & Release Decoupling
- Add `.dockerignore` and `.github/workflows/deploy-backend.yml` to the backend-only arm in `scripts/ci/classify-changed-paths.sh` and cover them in `scripts/ci/test-classify-changed-paths.sh` (replacing the prior placeholder test that treated `deploy-backend.yml` as an unknown workflow).
- Add `.dockerignore` and `.github/workflows/deploy-backend.yml` to `release-please-config.json` `exclude-paths` so backend container/CD changes never trigger Android version bumps or changelog entries.

## Risks / Trade-offs

- **Docker Build without local Docker daemon:** Local Windows dev machines without Docker cannot run `docker build` locally; we mitigate by testing minimal-context `./gradlew :backend:installDist --no-daemon` locally and validating the actual `docker/build-push-action` build on Ubuntu GitHub Actions runners.
- **Cold starts with scale-to-zero:** Cloud Run + Neon cold starts add ~1.5–4 s on idle wake-up. Mitigated by `--cpu-boost`, JDK 25 `-XX:+UseCompactObjectHeaders`, lean Ktor dependencies, and Android `WorkManager` timeouts (`>= 15 s`), with a concrete measurement protocol in `docs/operations/backend-deployment.md`.
- **Unprovisioned GCP/Neon environments:** Live deploy, cold-start measurement, and rollback drill cannot execute until the maintainer runs the bootstrap guide. Mitigated by keeping this OpenSpec change active with those tasks explicitly unchecked in `tasks.md`.
