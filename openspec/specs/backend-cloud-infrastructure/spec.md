# backend-cloud-infrastructure Specification

## Purpose

Provides reusable, EU-pinned OpenTofu infrastructure-as-code (`GCP europe-west1` + `Neon aws-eu-central-1`) with PBKDF2-encrypted remote state, strict IaC-vs-CD ownership boundaries, isolated Workload Identity Federation principals, and Neon Row-Level Security role separation.

## Requirements

### Requirement: EU-pinned reusable OpenTofu environment module
The repository SHALL provide a reusable OpenTofu module under `infra/modules/env/` that provisions all structural GCP (`europe-west1`) and Neon (`aws-eu-central-1`) resources for an environment (`testing` or `prod`) strictly inside EU regions.

#### Scenario: Testing environment instantiates the reusable module
- **WHEN** `tofu validate` runs against `infra/environments/testing/`
- **THEN** the configuration validates cleanly using `infra/modules/env/` with `gcp_region = "europe-west1"`, `neon_region_id = "aws-eu-central-1"`, and EU user-managed Secret Manager replication

#### Scenario: Non-EU region input is rejected
- **WHEN** a caller supplies a non-EU `gcp_region` or `neon_region_id` to `infra/modules/env/`
- **THEN** OpenTofu variable validation rejects the configuration before planning or applying

### Requirement: Client-side encrypted remote state
OpenTofu environment roots SHALL store state in an EU GCS backend (`europe-west1`) with native client-side encryption (`pbkdf2` key provider and `aes_gcm` method) enforced for both state and plan files.

#### Scenario: State and plan encryption is enforced
- **WHEN** OpenTofu initializes or operates on `infra/environments/testing/`
- **THEN** both `state` and `plan` blocks enforce `aes_gcm` encryption derived from `var.state_passphrase` (minimum 16 characters), preventing plaintext state persistence in GCS

### Requirement: Single-owner separation between OpenTofu and CD rollouts
OpenTofu SHALL manage Cloud Run v2 service and migration job shells while ignoring container image, environment variables, args, and traffic shifts so `.github/workflows/deploy-backend.yml` remains the sole owner of application rollouts and instant rollbacks.

#### Scenario: CD deploys a new revision or shifts rollback traffic
- **WHEN** `.github/workflows/deploy-backend.yml` deploys a new `@sha256:...` digest or an operator shifts traffic back to an earlier healthy revision
- **THEN** a subsequent `tofu plan` reports zero drift on container image, env vars, args, or traffic allocation

### Requirement: Isolated Workload Identity Federation and least-privilege IAM
Each environment SHALL configure one GitHub Actions WIF pool with distinct OIDC providers stamped with unique `attribute.tempo_principal` claims so deploy, read-only PR plan, and protected apply service accounts cannot impersonate one another, and `github-infra-apply` SHALL NOT hold secret-payload read permissions.

#### Scenario: Secret Manager payloads remain inaccessible to IaC roles
- **WHEN** OpenTofu applies IAM bindings for `github-infra-plan`, `github-infra-apply`, `tempo-backend-<env>-runtime`, and `tempo-backend-<env>-migrator`
- **THEN** only `runtime` reads `DATABASE_URL_*`, `AUTH_JWT_SECRET_*`, and `AUTH_TOKEN_PEPPER_*`, only `migrator` reads `DATABASE_MIGRATION_URL_*`, and neither `github-infra-plan` nor `github-infra-apply` holds `secretmanager.versions.access`

#### Scenario: Apply provider enforces main branch and protected environment claims
- **WHEN** a GitHub Actions workflow attempts to exchange an OIDC token via the `github-infra-apply` WIF provider
- **THEN** GCP accepts the token only when `repository`, `ref == 'refs/heads/main'`, `environment == 'infra-<env>'`, and `job_workflow_ref` for `.github/workflows/infra.yml@refs/heads/main` all match

### Requirement: Neon RLS role boundary preservation
OpenTofu SHALL provision the Neon project, default branch, `tempo` database, and `tempo_migrator` owner role with auto-suspend and strict CU caps, and SHALL NOT provision `tempo_app` via `neon_role` so `tempo_app` can be created via SQL with `NOBYPASSRLS`.

#### Scenario: Testing Neon compute enforces cost guardrails
- **WHEN** `infra/modules/env/` provisions the `testing` Neon project
- **THEN** Postgres 17 is provisioned in `aws-eu-central-1` with `neon_suspend_timeout_seconds = null` (Neon Free's fixed 5-minute auto-suspend; explicit override returns HTTP 412), `autoscaling_limit_min_cu = 0.25`, `autoscaling_limit_max_cu = 0.5`, and `history_retention_seconds = 21600`

### Requirement: Runtime auth secret wiring in testing CD workflow
`.github/workflows/deploy-backend.yml` SHALL mount `DATABASE_URL`, `AUTH_JWT_SECRET`, and `AUTH_TOKEN_PEPPER` from EU-pinned Secret Manager secrets when deploying the `testing` Cloud Run service so startup `AppConfig` validation succeeds.

#### Scenario: Testing deployment starts with required secrets
- **WHEN** `.github/workflows/deploy-backend.yml` deploys `tempo-backend-testing`
- **THEN** the revision mounts `DATABASE_URL_TESTING:latest`, `AUTH_JWT_SECRET_TESTING:latest`, and `AUTH_TOKEN_PEPPER_TESTING:latest`, and passes optional Google OAuth client IDs only when configured
