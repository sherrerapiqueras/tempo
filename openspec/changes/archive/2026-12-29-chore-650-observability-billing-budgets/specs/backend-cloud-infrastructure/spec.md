# Spec Delta

## ADDED Requirements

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
`infra/modules/env/` SHALL provision a maintainer email channel, a configurable multi-region HTTP uptime check with a two-region failure alert, and a PromQL 5xx alert requiring `> 5%` errors over 5 minutes with `>= 10` requests. `alert_email` and `billing_account_id` SHALL be marked sensitive and passed via environment variables or CI secrets.

#### Scenario: Testing uptime check preserves Neon Free compute quota
- **WHEN** `infra/environments/testing/` instantiates `infra/modules/env/`
- **THEN** the uptime check probes `GET /health/live` every `900s` (with `alignment_period = "1200s"` and `duration = "1800s"`) so periodic health probes do not wake Neon Free compute

#### Scenario: Alerting secrets are not exposed in tracked files or logs
- **WHEN** `.github/workflows/infra.yml` runs `plan-testing` or `apply-testing`
- **THEN** `TF_VAR_alert_email` and `TF_VAR_billing_account_id` are supplied from GitHub Secrets and marked `sensitive = true` in OpenTofu

### Requirement: GCP monthly billing budget guardrails
`infra/modules/env/` SHALL provision a project-scoped monthly `google_billing_budget` in the billing account currency (`EUR` by default, configurable via `billing_budget_currency`) targeting `projects/<project_number>` with `CURRENT_SPEND` thresholds at `17%`, `50%`, and `100%`, a `FORECASTED_SPEND` threshold at `100%`, and the maintainer email notification channel attached.

#### Scenario: Testing environment caps budget alerting at 30 EUR (5 / 15 / 30 EUR)
- **WHEN** OpenTofu provisions billing guardrails for `testing`
- **THEN** a monthly `30 EUR` budget scoped to `tempo-backend-testing`'s numeric project ID alerts on current spend at `17%`, `50%`, and `100%`, and on forecasted spend at `100%`, with `CURRENT_SPEND` rules ordered before `FORECASTED_SPEND`
