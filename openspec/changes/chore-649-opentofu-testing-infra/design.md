# Design: OpenTofu IaC Scaffold & Live Testing Provisioning (#649)

## Context

`docs/design/backend-hosting.md` (#280) and `docs/operations/backend-deployment.md` (#288) define Tempo's EU hosting topology: Google Cloud Run (`europe-west1`), Artifact Registry (`europe-west1`), EU Secret Manager (`europe-west1`), and Neon Serverless Postgres (`eu-central-1`, Postgres 17). Two codebase findings shape this design:

1. `AppConfig.kt` requires `AUTH_JWT_SECRET` and `AUTH_TOKEN_PEPPER` (minimum 32 UTF-8 bytes) alongside `DATABASE_URL` when `TEMPO_ENV=testing|production`, whereas `.github/workflows/deploy-backend.yml` previously mounted only `DATABASE_URL`.
2. Migration `V3__create_linked_identities.sql` executes `REVOKE TEMPORARY ON DATABASE` and defines `SECURITY DEFINER` helpers over `FORCE ROW LEVEL SECURITY` tables. On Neon, `tempo_migrator` must be the Neon-managed database owner, while `tempo_app` MUST be created via SQL with `NOBYPASSRLS` (never via `neon_role`, which grants `neon_superuser` / `BYPASSRLS`).

## Decisions

### 1. Project & Neon Isolation (Zero-Redundancy Reusable Module)
- **GCP projects:** Create dedicated `tempo-backend-testing` now (and `tempo-backend-prod` in #651) attached to the same GCP Billing Account. Leave the existing `tempo` Google Play project untouched.
- **Neon projects:** Create dedicated `tempo-testing` now (and `tempo-prod` in #651) inside one Neon organization using `aws-eu-central-1`, Postgres 17, `neon_suspend_timeout_seconds = null` (uses Neon Free's fixed 5-minute auto-suspend; sending an explicit override returns HTTP 412 on Free tier), `0.25–0.5` CU cap, and `history_retention_seconds = 21600` (6 hours on Free).
- **Reusable module:** `infra/modules/env/` owns all structural resources; each environment root under `infra/environments/<env>/` is a ~30-line caller. `create_artifact_registry` defaults to `true` so #651 can optionally share testing's Artifact Registry repository via a single cross-project `roles/artifactregistry.reader` binding.

### 2. Client-Side Encrypted Remote State (GCS EU + PBKDF2)
- State lives in a dedicated EU GCS bucket (`europe-west1`, uniform bucket-level access, public access prevention, versioning enabled), passed via `-backend-config="bucket=..."` (or gitignored `backend.hcl`) so bucket names stay configurable across environments.
- OpenTofu native `encryption` uses `key_provider "pbkdf2"` + `method "aes_gcm"` with `enforced = true` on both `state` and `plan`. This costs `$0/mo`, needs zero KMS keyring bootstrap, and prevents GCP from reading state contents.
- For offline CI validation (`tofu init -backend=false && tofu validate`), `.github/workflows/infra.yml` passes a non-secret dummy `TF_VAR_state_passphrase` (32+ chars) so fork PRs and pre-bootstrap runs validate cleanly without real credentials.

### 3. Hardened CI `tofu apply` & WIF Principal Isolation
- One `github-pool` WIF pool hosts three OIDC providers inside each GCP project. Because IAM `principalSet` binds at pool scope rather than provider scope, each provider stamps a unique immutable `attribute.tempo_principal`:
  - `github-deploy`: `repository + ':deploy'`, restricted to `refs/heads/main` and `job_workflow_ref == '.../deploy-backend.yml@refs/heads/main'` (no `assertion.environment` mapping).
  - `github-infra-plan`: `repository + ':infra-plan'`, restricted to `job_workflow_ref.startsWith('.../infra.yml@')` (no `assertion.environment` mapping). Strictly read-only (`viewer`, `iam.securityReviewer`, `secretmanager.viewer`, state `storage.objectViewer`).
  - `github-infra-apply`: `repository + ':infra-apply'`, restricted to `refs/heads/main`, `environment == 'infra-<env>'` (protected GitHub Environment with required reviewer), and `job_workflow_ref == '.../infra.yml@refs/heads/main'`. Uses scoped admin roles (never `roles/owner`), SA-scoped `roles/iam.serviceAccountUser` on runtime & migrator SAs, bucket-scoped `roles/storage.admin` strictly on the state bucket, and a custom `tempoInfraSecretAdmin` role omitting `secretmanager.versions.access` so CI cannot read secret payloads.
- Bootstrap apply #1 runs once locally (chicken-and-egg before the WIF pool exists); subsequent changes run via PR plan + manual `workflow_dispatch` apply on `main`.

### 4. Empty-Secret Bootstrap & Single-Owner Cloud Run Shells
- OpenTofu creates the 4 EU-pinned Secret Manager secret containers with zero `google_secret_manager_secret_version` resources, keeping secret values completely out of `tfstate`.
- Cloud Run v2 service and migration Job shells initialize with `us-docker.pkg.dev/cloudrun/container/hello` and no secret env mounts, with `lifecycle.ignore_changes` covering `image`, `env`, `args`, `traffic`, `client`, and `client_version`. This prevents empty-secret chicken-and-egg failures on apply #1 and guarantees `.github/workflows/deploy-backend.yml` rollouts and instant traffic-shift rollbacks never drift against `tfstate`.

### 5. Neon Role & Schema Provider Choice
- Uses stable `kislerdm/neon` (`~> 0.18.0`) because `neondatabase/neon` only publishes `-beta.*` releases (`v0.19.0-beta.5`).
- `neon_project.branch` provisions the default branch named `var.env`, database `tempo`, and owner role `tempo_migrator` atomically. `tempo_app` is intentionally NOT declared as a `neon_role`; it is created via SQL during bootstrap with `LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS`.

### 6. CI Path Isolation & CD Auth Secrets
- `scripts/ci/classify-changed-paths.sh` places `infra/*` and `.github/workflows/infra.yml` in the non-Android/non-Gradle-backend arm so infra PRs skip heavy Gradle builds while `.github/workflows/infra.yml` runs OpenTofu checks and `✅ CI Status` stays green.
- `.dockerignore` excludes `infra`; `.gitignore` excludes `.terraform/`, `*.tfstate*`, `*.tfplan`, `backend.hcl`, and `*.tfvars` (except `*.tfvars.example`).
- `.github/workflows/deploy-backend.yml` mounts `AUTH_JWT_SECRET_TESTING:latest` and `AUTH_TOKEN_PEPPER_TESTING:latest` alongside `DATABASE_URL_TESTING:latest`, and appends optional `GOOGLE_OAUTH_CLIENT_IDS` / `GOOGLE_WEB_CLIENT_ID` only when configured.

## Risks / Trade-offs

- **PBKDF2 passphrase loss:** Losing `TOFU_STATE_PASSPHRASE_TESTING` renders encrypted GCS state unreadable. Mitigated by storing it in the maintainer's password manager and GitHub Secrets (and enabling GCS Object Versioning).
- **WIF attribute condition strictness:** Any workflow rename requires updating the `job_workflow_ref` condition via local apply or prior PR ordering.
- **Unprovisioned cloud accounts:** Live apply, deploy, cold-start, and rollback tasks stay unchecked in `tasks.md` until the maintainer completes the guided console bootstrap.
