# Proposal

## Why

GitHub issues #273, #280, #288, and #289 delivered Tempo's EU hosting design, container image, pre-deploy Flyway CLI, CD workflow (`deploy-backend.yml`), and operational runbooks, but no cloud infrastructure is provisioned as code yet. Issue #649 (part of epic #648) closes this gap by scaffolding reusable OpenTofu IaC under `infra/` with strict EU residency and client-side encrypted remote state, wiring CI/CD separation so infrastructure and application deploys never fight each other, and guiding live provisioning and verification of the `testing` environment so `openspec/changes/feat-288-container-staging-deploy` can be archived.

## What Changes

- Scaffold `infra/` using OpenTofu (`>= 1.9.0`) with a reusable `env` module (`infra/modules/env/`) and a thin `testing` root (`infra/environments/testing/`):
  - Required GCP APIs (`run`, `artifactregistry`, `secretmanager`, `iam`, `iamcredentials`, `cloudresourcemanager`, `serviceusage`) with `disable_on_destroy = false`.
  - EU Artifact Registry repository (`europe-west1`) with image retention cleanup policies (keep 5 recent versions, delete untagged older than 7 days).
  - Five least-privilege service accounts separating runtime serving, Flyway migration execution, backend CD deploy, read-only PR `tofu plan`, and protected `tofu apply` (using a custom secret-container IAM role so `github-infra-apply` can never read secret payloads).
  - One GitHub Actions Workload Identity Federation (WIF) pool with three isolated OIDC providers pinned via distinct `attribute.tempo_principal` claims and workflow/ref/environment conditions.
  - Four EU user-managed (`europe-west1`) Secret Manager secret containers (`DATABASE_URL_*`, `DATABASE_MIGRATION_URL_*`, `AUTH_JWT_SECRET_*`, `AUTH_TOKEN_PEPPER_*`) with no secret versions stored in OpenTofu state.
  - Cloud Run v2 service (`tempo-backend-<env>`) and pre-deploy migration Job (`tempo-backend-<env>-migrate`) shells with `lifecycle.ignore_changes` on container image, env, args, and traffic so `.github/workflows/deploy-backend.yml` remains the sole owner of image rollouts and instant rollbacks.
  - Neon Serverless Postgres project (`aws-eu-central-1`, Postgres 17, 5-minute auto-suspend, `0.25–0.5` CU cap for testing), `tempo_migrator` owner role, and `tempo` database (`tempo_app` intentionally provisioned out-of-band via SQL to guarantee `NOBYPASSRLS`).
- Configure OpenTofu GCS remote state (`europe-west1`) with native client-side encryption (`pbkdf2` + `aes_gcm`, `enforced = true` on both `state` and `plan`).
- Add `.github/workflows/infra.yml` for path-filtered `tofu fmt -check`, `tofu validate`, read-only same-repo PR `tofu plan -lock=false`, and `workflow_dispatch` `tofu apply` gated by the protected `infra-testing` GitHub Environment.
- Update `.github/workflows/deploy-backend.yml` to mount the now-required `AUTH_JWT_SECRET_TESTING` and `AUTH_TOKEN_PEPPER_TESTING` secrets (and optional Google OAuth env vars when configured).
- Update `scripts/ci/classify-changed-paths.sh`, `scripts/ci/test-classify-changed-paths.sh`, `.dockerignore`, and `.gitignore` so `infra/**` and `.github/workflows/infra.yml` never trigger Android CI, Gradle backend CI, Docker context bloat, or `release-please`.
- **Non-goals (handled in sibling issues):**
  - Cloud Logging 14-day retention, Cloud Monitoring log-based metrics, uptime/5xx alerts, and `$5 / $15 / $30` billing budgets (#650).
  - Production environment instantiation, custom API domain, Neon Launch 7-day PITR, daily encrypted `pg_dump` backups to EU GCS, digest promotion workflow, `commitSha` build metadata, and production Google OAuth client ID (#651).
  - Any changes to `:app`, `:backend` Kotlin code, or Android release automation.

## Capabilities

### New Capabilities
- `backend-cloud-infrastructure`: Reusable OpenTofu EU cloud infrastructure provisioning (`GCP europe-west1` + `Neon eu-central-1`), PBKDF2-encrypted remote state, strict IaC-vs-CD ownership boundaries, WIF per-role isolation, and Neon RLS role separation.

### Modified Capabilities
- `backend-ci-pipeline`: Add path-filtered isolation for `infra/**` and `.github/workflows/infra.yml` so infrastructure changes validate via OpenTofu CI without triggering Android CI or Gradle backend CI.

## Impact

- New files: `infra/README.md`, `infra/modules/env/*.tf`, `infra/environments/testing/*.tf`, `infra/environments/testing/*.example`, `.github/workflows/infra.yml`.
- Updated files: `.github/workflows/deploy-backend.yml`, `scripts/ci/classify-changed-paths.sh`, `scripts/ci/test-classify-changed-paths.sh`, `.dockerignore`, `.gitignore`.
- No `:app` or `:backend` Kotlin code changes; Android `release-please` remains scoped strictly to `app/`.
- Live `testing` verification (Phase 2 & 3) will complete Section 6 and archive `openspec/changes/feat-288-container-staging-deploy`.
