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

### Requirement: EU-pinned Cloud Logging retention and residency
`infra/modules/env/` SHALL manage a 7–14 day retention window (defaulting to 14 days, aligned with `#279`) on both the global `_Default` Cloud Logging bucket and a dedicated EU regional bucket (`tempo-logs-eu` in `var.gcp_region`), route Cloud Run service and job logs to `tempo-logs-eu`, and exclude those Cloud Run logs from `_Default` to prevent duplication outside the EU.

#### Scenario: Testing environment routes Cloud Run logs exclusively to EU bucket with 14-day retention
- **WHEN** OpenTofu configures logging for `testing`
- **THEN** both `_Default` (`global`) and `tempo-logs-eu` (`europe-west1`) enforce `retention_days = 14`, `tempo-cloud-run-eu-logs` sinks Cloud Run service and job logs to `tempo-logs-eu`, and `exclude-cloud-run-from-default` drops those entries from `_Default`

#### Scenario: Retention outside 7–14 days is rejected
- **WHEN** a caller supplies `log_retention_days` outside `7..14`
- **THEN** OpenTofu variable validation rejects the configuration before planning or applying

### Requirement: Bucket-scoped Cloud Monitoring log-based metrics
`infra/modules/env/` SHALL provision all five Cloud Monitoring log-based metrics (`tempo.sync.pushes_accepted`, `tempo.sync.conflicts_resolved`, `tempo.sync.batches_rejected`, `tempo.db.pool.waiting`, `tempo.db.query.duration_ms`) scoped to the EU regional log bucket `tempo-logs-eu` with filters, value extractors, labels, and distribution buckets matching `StructuredLogBackendMetrics`.

#### Scenario: All five metrics match emitted structured JSON fields
- **WHEN** OpenTofu provisions observability resources for an environment
- **THEN** each metric filters `resource.type="cloud_run_revision" AND jsonPayload.event_type="metric"` on `tempo-logs-eu` and extracts the exact labels (`strategy`, `error_code`, `operation`, `success`) and distribution values (`pool_waiting`, `duration_ms`) emitted by `:backend`

### Requirement: Parameterized anti-flap alerting policies and sensitive alert inputs
`infra/modules/env/` SHALL provision a maintainer email channel, a PromQL 5xx alert requiring `> 5%` errors over 5 minutes with `>= 10` requests, and an optionally enabled (`enable_uptime_check`, default `true`) multi-region HTTP uptime check paired with a two-region failure alert. `alert_email` and `billing_account_id` SHALL be marked sensitive and passed via environment variables or CI secrets.

#### Scenario: Testing uptime check preserves Neon Free compute quota
- **WHEN** `infra/environments/testing/` instantiates `infra/modules/env/` with `enable_uptime_check = false`
- **THEN** neither `google_monitoring_uptime_check_config.backend_health` nor `google_monitoring_alert_policy.service_down` is provisioned, `uptime_check_id` outputs `null`, Cloud Run and Neon Free compute can scale to zero without periodic probe wakeups, and the maintainer email channel, 5xx PromQL alert, EU logging, log-based metrics, and billing budget remain active

#### Scenario: Environments with uptime monitoring enabled provision multi-region probes and service-down alerts
- **WHEN** an environment (such as `prod`) instantiates `infra/modules/env/` with `enable_uptime_check = true` (the module default)
- **THEN** OpenTofu provisions the multi-region HTTP uptime check (`EUROPE`, `USA_VIRGINIA`, `ASIA_PACIFIC`), attaches the two-region failure `service_down` alert policy to the maintainer email channel, and exports the created `uptime_check_id`

#### Scenario: Alerting secrets are not exposed in tracked files or logs
- **WHEN** `.github/workflows/infra.yml` runs `plan-testing` or `apply-testing`
- **THEN** `TF_VAR_alert_email` and `TF_VAR_billing_account_id` are supplied from GitHub Secrets and marked `sensitive = true` in OpenTofu

### Requirement: GCP monthly billing budget guardrails
`infra/modules/env/` SHALL provision a project-scoped monthly `google_billing_budget` in the billing account currency (`EUR` by default, configurable via `billing_budget_currency`) targeting `projects/<project_number>` with `CURRENT_SPEND` thresholds at `17%`, `50%`, and `100%`, a `FORECASTED_SPEND` threshold at `100%`, and the maintainer email notification channel attached.

#### Scenario: Testing environment caps budget alerting at 30 EUR (5 / 15 / 30 EUR)
- **WHEN** OpenTofu provisions billing guardrails for `testing`
- **THEN** a monthly `30 EUR` budget scoped to `tempo-backend-testing`'s numeric project ID alerts on current spend at `17%`, `50%`, and `100%`, and on forecasted spend at `100%`, with `CURRENT_SPEND` rules ordered before `FORECASTED_SPEND`
