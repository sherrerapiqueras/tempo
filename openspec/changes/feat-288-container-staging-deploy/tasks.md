# Tasks: Container Image, Staging Environment & Deploy Pipeline (#288)

## 1. Layered Container Image & Build Context

- [x] 1.1 Create root `.dockerignore` excluding Android modules, docs, OpenSpec, and local build/secret files, and verify minimal-context `:backend:installDist` succeeds without `app/` or `benchmark/`
- [x] 1.2 Create multi-stage `backend/Dockerfile` (`eclipse-temurin:25-jdk` builder + non-root `eclipse-temurin:25-jre` runtime) splitting third-party dependency jars and `backend*.jar` into separate `COPY` layers, exposing `8080`, and supporting `MainKt` default `CMD` plus `MigrateMainKt` override; verify `installDist` jar layout and JDK 25 JVM flags (`-XX:MaxRAMPercentage=75.0 -XX:+UseCompactObjectHeaders`)

## 2. Pre-Deploy Flyway Migration CLI Entrypoint

- [x] 2.1 Implement `backend/src/main/kotlin/com/mandrecode/tempo/backend/core/db/MigrateMain.kt` with thin `main()` entrypoint and Kover-measured `MigrationCli.runMigrations(env, migrator)` reading `DATABASE_MIGRATION_URL` (with `DATABASE_MIGRATOR_URL` fallback) + `TEMPO_ENV`, running `DatabaseMigrator` (never `clean`), redacting secrets, and failing fast on missing/invalid config; exclude `MigrateMainKt` alongside `MainKt` in `backend/build.gradle.kts`
- [x] 2.2 Add unit tests in `backend/src/test/kotlin/com/mandrecode/tempo/backend/core/db/MigrationCliTest.kt` covering valid env execution, fallback env vars, missing/blank/non-Postgres URL failures, secret redaction in error messages, `-pooler.` warning handling, `LOG_FORMAT` selection, and `TEMPO_ENV` validation; verify tests pass via `.\gradlew.bat :backend:test` (non-Docker suite) and Kover thresholds remain >= 80% line / 70% branch

## 3. Staging CI/CD Workflow & Path/Release Isolation

- [x] 3.1 Create `.github/workflows/deploy-backend.yml` building/validating `backend/Dockerfile` unconditionally on `push` to `main` (backend/build/container paths) and `workflow_dispatch`, and safely gating live WIF OIDC auth, Artifact Registry (`europe-west1`) SHA+`staging` push, pre-deploy Cloud Run Job migration (`MigrateMainKt`), Cloud Run staging deploy (`--cpu-boost`, `--min-instances=0`, restricted `DATABASE_URL_STAGING`), and `/health/live` + `/health/ready` verification on `vars.GCP_PROJECT_ID` / `vars.GCP_WIF_PROVIDER` / `vars.GCP_DEPLOY_SERVICE_ACCOUNT`
- [x] 3.2 Update `scripts/ci/classify-changed-paths.sh`, `scripts/ci/test-classify-changed-paths.sh`, and `release-please-config.json` so `.dockerignore` and `.github/workflows/deploy-backend.yml` classify as backend-only and are excluded from Android releases; verify `bash scripts/ci/test-classify-changed-paths.sh` passes

## 4. Operations, Bootstrap, Production, Rollback & Cold-Start Runbook

- [x] 4.1 Create `docs/operations/backend-deployment.md` documenting GCP (`europe-west1`) + Neon (`eu-central-1`) staging bootstrap commands, GitHub Variables & GCP Secret Manager inventory, pre-deploy migration & expand/contract ordering rules, production deployment path (Neon Launch 7-day PITR, daily encrypted `pg_dump` to EU GCS, custom domain `api.<tempo-domain>`, manual/tag promotion), Cloud Run traffic-shift rollback procedure, and cold-start measurement procedure (`WorkManager` >= 15s timeout)
- [x] 4.2 Link `docs/operations/backend-deployment.md` from `docs/agents/BACKEND.md` and `docs/README.md` and verify all documented commands, env var names, and file paths match the implementation

## 5. Automated Quality & Spec Verification

- [x] 5.1 Run `.\gradlew.bat ktlintFormat`, `.\gradlew.bat :backend:ktlintCheck :backend:detekt :backend:compileKotlin :backend:compileTestKotlin`, non-Docker unit tests, `bash scripts/ci/test-classify-changed-paths.sh`, and `openspec validate feat-288-container-staging-deploy --strict` and verify all pass with zero detekt baseline

## 6. Live Staging Bootstrap & Verification (Manual — Pending GCP/Neon Provisioning)

- [ ] 6.1 Provision GCP project (`europe-west1`), Workload Identity Federation pool/provider, Artifact Registry repository, Secret Manager secrets (`DATABASE_URL_STAGING`, `DATABASE_MIGRATION_URL_STAGING`), least-privilege service accounts, and Neon (`eu-central-1`) staging branch with `tempo_migrator` and `tempo_app` (`NOBYPASSRLS`) roles following `docs/operations/backend-deployment.md`
- [ ] 6.2 Configure GitHub repository variables (`GCP_PROJECT_ID`, `GCP_WIF_PROVIDER`, `GCP_DEPLOY_SERVICE_ACCOUNT`, `GCP_REGION`, `ARTIFACT_REGISTRY_REPO`), merge to `main` (or trigger `workflow_dispatch`), and verify automatic staging deployment reaches `200 OK` on both `GET /health/live` and `GET /health/ready`
- [ ] 6.3 Measure and record actual staging cold-start vs warm request latency (Cloud Run scale-to-zero + Neon auto-suspend wake-up) in `docs/operations/backend-deployment.md` and confirm it sits comfortably below Android `WorkManager`'s `>= 15s` timeout
- [ ] 6.4 Execute and record a live staging rollback drill (Cloud Run traffic shift to prior healthy revision + `pg_restore` verification into a clean staging/local Postgres instance) and confirm service health post-rollback

## Workflow follow-up

- Archive this OpenSpec change (`openspec-archive-change`) only after Section 6 live staging bootstrap, cold-start measurement, and rollback drill tasks are completed and verified.
