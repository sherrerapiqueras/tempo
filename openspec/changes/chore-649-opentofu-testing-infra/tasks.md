# Tasks: OpenTofu IaC Scaffold & Live Testing Environment (#649)

## 1. OpenTofu Scaffold (`infra/`)

- [x] 1.1 Create reusable `infra/modules/env/` module (`versions.tf`, `variables.tf`, `apis.tf`, `artifact_registry.tf`, `secrets.tf`, `iam.tf`, `wif.tf`, `cloud_run.tf`, `neon.tf`, `outputs.tf`) enforcing EU regions, zero secret versions in state, custom `tempoInfraSecretAdmin` without payload read access, isolated `tempo_principal` WIF bindings, `ignore_changes` on Cloud Run shells, and `neon_project` with `tempo_migrator` only; verify against provider schemas and `tofu validate`
- [x] 1.2 Create `infra/environments/testing/` root (`backend.tf`, `variables.tf`, `main.tf`, `outputs.tf`, `terraform.tfvars.example`, `backend.hcl.example`) with PBKDF2 `aes_gcm` enforced encryption on state and plan, plus `infra/README.md`; verify `tofu fmt -check -recursive infra` and `tofu validate` pass

## 2. CI/CD Workflows & Path Isolation

- [x] 2.1 Create `.github/workflows/infra.yml` (SHA-pinned actions, path-filtered to `infra/**` and `.github/workflows/infra.yml`) running unconditional `tofu fmt -check` + `tofu validate`, gated same-repo PR `tofu plan -lock=false`, and protected `infra-testing` `workflow_dispatch` `tofu apply`
- [x] 2.2 Update `.github/workflows/deploy-backend.yml` to mount `AUTH_JWT_SECRET_TESTING:latest` and `AUTH_TOKEN_PEPPER_TESTING:latest` alongside `DATABASE_URL_TESTING:latest` and optionally pass Google OAuth env vars when configured
- [x] 2.3 Update `scripts/ci/classify-changed-paths.sh`, `scripts/ci/test-classify-changed-paths.sh`, `.dockerignore`, and `.gitignore`; verify `bash scripts/ci/test-classify-changed-paths.sh` passes with 0 failures

## 3. Phase 1 Static Validation

- [x] 3.1 Generate cross-platform `infra/environments/testing/.terraform.lock.hcl` (`darwin_arm64`, `linux_amd64`), verify `tofu fmt -check -recursive infra`, `tofu init -backend=false && tofu validate`, `bash scripts/ci/test-classify-changed-paths.sh`, and `openspec validate chore-649-opentofu-testing-infra --strict` all pass

## 4. Phase 2 — Guided Live GCP & Neon Bootstrap (Manual / Interactive)

- [x] 4.1 Create GCP Billing Account and dedicated `tempo-backend-testing` project (leaving `tempo` untouched), authenticate `gcloud`, and create EU GCS state bucket (`europe-west1`, uniform access, public-access prevention, versioning)
- [x] 4.2 Create Neon account/org (Free tier) and generate `NEON_API_KEY`; generate strong `TOFU_STATE_PASSPHRASE_TESTING`, `AUTH_JWT_SECRET_TESTING`, `AUTH_TOKEN_PEPPER_TESTING`, and `TEMPO_APP_DB_PASSWORD`
- [x] 4.3 Run one-time local bootstrap `tofu init` + `tofu plan` + `tofu apply` against `infra/environments/testing/`
- [x] 4.4 Provision SQL `tempo_app` (`NOBYPASSRLS`) role on Neon `tempo-testing` via `psql` (`postgres:17-alpine`) and populate version 1 of all 4 EU Secret Manager secrets via `gcloud secrets versions add --data-file=-`
- [x] 4.5 Create protected GitHub Environment `infra-testing` (Required Reviewer: `sherrerapiqueras`) and configure GitHub repo variables & secrets (`GCP_*`, `TOFU_STATE_BUCKET_TESTING`, `TOFU_STATE_PASSPHRASE_TESTING`, `NEON_API_KEY`)

## 5. Phase 3 — Live Testing Verification & Drills

- [ ] 5.1 Verify `.github/workflows/infra.yml` passes `fmt`, `validate`, and read-only `plan` with zero drift and skips Android/Gradle backend CI
- [ ] 5.2 Run `.github/workflows/deploy-backend.yml` on `main` and verify pre-deploy Flyway Job (`V1`–`V4`) and `200 OK` on `GET /health/live` and `GET /health/ready`
- [ ] 5.3 Measure and record cold-start vs warm latency (after >= 16 min idle) in `docs/operations/backend-deployment.md` against Android `WorkManager` `>= 15s` timeout
- [ ] 5.4 Execute and record live rollback drill (Cloud Run traffic shift + zero OpenTofu drift + `pg_dump`/`pg_restore` into clean Postgres 17) in `docs/operations/backend-deployment.md` and update `docs/agents/BACKEND.md`
- [ ] 5.5 Check off Section 6 and archive `openspec/changes/feat-288-container-staging-deploy`

## Workflow follow-up

- Archive `chore-649-opentofu-testing-infra` once Sections 4 and 5 are complete and verified.
