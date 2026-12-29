## Context

GitHub `#649` established `infra/modules/env/`, `infra/environments/testing/`, encrypted EU GCS state, isolated WIF identities, and `.github/workflows/infra.yml`. Live inspection for `#650` surfaced three key constraints:

1. GCP Billing Account `Tempo` is billed in **`EUR`**, and Cloud Billing Budgets require `currency_code` to match the billing account currency.
2. Probing `GET /health/ready` every `60s` keeps both Cloud Run and Neon awake 24/7 (~180 CU-h/mo at 0.25 CU, exceeding Neon Free's 100 CU-h/mo quota).
3. The stable `kislerdm/neon` (`~> 0.18.0`) OpenTofu provider does not expose a billing/quota alert resource; Neon alerts must be configured in the Neon Console.

## Goals / Non-Goals

**Goals:**
- Keep all Cloud Run runtime/job logs strictly in EU (`europe-west1`) with 14-day retention (`#279`).
- Codify all 5 log-based metrics from `docs/operations/backend-observability-runbook.md` matching `StructuredLogBackendMetrics` JSON output verbatim.
- Provision anti-flap uptime and 5xx alerting plus GCP monthly budget alerts without burning Neon Free quota on `testing`.
- Prevent personal email or billing account IDs from leaking into the public repository or CI logs.

**Non-Goals:**
- Provisioning the `prod` environment or Neon Launch PITR/backups (tracked in `#651`).
- Adding Prometheus, Grafana, or OpenTelemetry collector infrastructure.
- Changing `:backend` metric emission code or `:app` code.

## Decisions

### 1. Strict EU log residency with dual 14-day retention
- Update `_Default` (`location = "global"`) to `retention_days = 14`.
- Create regional bucket `tempo-logs-eu` (`location = var.gcp_region`, `retention_days = 14`).
- Route `resource.type="cloud_run_revision" OR resource.type="cloud_run_job"` via `google_logging_project_sink.cloud_run_eu_logs` (`unique_writer_identity = true`, matching how `hashicorp/google` v8 refreshes same-project sinks whose GCP response omits `writerIdentity` and preventing perpetual `true -> false` drift) into `tempo-logs-eu`.
- Add `google_logging_project_exclusion.exclude_cloud_run_from_default` with the same filter so Cloud Run logs are not duplicated into the global `_Default` bucket.
- Scope all 5 `google_logging_metric` resources to `tempo-logs-eu` via `bucket_name`.

### 2. Parameterized uptime check to protect Neon Free quota
- Expose `uptime_check_host`, `uptime_check_path`, `uptime_check_period`, `uptime_check_timeout`, `uptime_check_alignment_period`, and `uptime_check_alert_duration` on `infra/modules/env/`.
- On `testing`: use `GET /health/live` every `900s` (`alignment_period = "1200s"`, `duration = "1800s"`) so uptime checks incur zero Neon Free CU-hours.
- On `prod` (`#651`): switch to `GET /health/ready` with `60s`/`180s` (or tuned cadence suited to Neon Launch).
- Set `disable_metric_validation = true` and `sum by (service_name)` on the PromQL 5xx error-rate alert so greenfield environments apply cleanly before receiving traffic and incidents retain the `service_name` label.

### 3. GCP Billing Budget in account currency (`EUR`) with drift guards
- Store `alert_email` and `billing_account_id` as GitHub Secrets (`ALERT_EMAIL`, `GCP_BILLING_ACCOUNT_ID`) mapped to `TF_VAR_*` and marked `sensitive = true` in OpenTofu. Mark `billing_budget_name` output `sensitive = true` because its resource name embeds `billingAccounts/<ID>`.
- Reference `projects/${data.google_project.this.number}` (numeric project number) in `budget_filter.projects` to avoid ID-vs-number perpetual drift.
- Order `threshold_rules` with all `CURRENT_SPEND` rules (`0.17`, `0.50`, `1.00`) before `FORECASTED_SPEND` (`1.00`) to avoid GCP API ordering drift.
- Enable `user_project_override = true` and `billing_project = var.gcp_project_id` on the `google` provider because Cloud Billing Budgets API requires a quota project.

### 4. Least-privilege IAM extensions
- Enable `logging.googleapis.com`, `monitoring.googleapis.com`, and `billingbudgets.googleapis.com`.
- Grant `github-infra-apply` project roles `roles/logging.configWriter` (no log payload read), `roles/monitoring.admin`, and `roles/serviceusage.serviceUsageConsumer`.
- Grant `github-infra-plan` project role `roles/serviceusage.serviceUsageConsumer`.
- Grant Billing Account IAM out-of-band once (`roles/billing.viewer` for `github-infra-plan`, `roles/billing.costsManager` for `github-infra-apply`) because project-level IaC cannot grant billing-account-level roles.

### 5. Neon alerts handled via Console + Runbook
- Document exact Neon Console quota/billing alert steps in `infra/README.md` and `docs/operations/backend-observability-runbook.md` (updated and verified in PR 2) because `kislerdm/neon` provides no alert resource.

## Risks / Trade-offs

- **No historical metric backfill:** Bucket-scoped log-based metrics only evaluate logs ingested after creation; this is expected on `testing` and verified via live test requests in Phase 2.
- **Email verification required:** Cloud Monitoring email notification channels require clicking the verification link sent by Google or testing alert delivery in Phase 2.
- **`_Default` bucket adoption:** `google_logging_project_bucket_config` natively updates the pre-existing `_Default` bucket in place; confirm cleanly in PR 1 `plan-testing`.
- **Budget currency coupling:** Defaulting `billing_budget_currency` to `"EUR"` matches the live billing account; variable validation allows `"EUR"` or `"USD"` if a future account differs.
