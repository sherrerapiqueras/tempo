## Why

Tempo's testing backend environment is live on GCP (`europe-west1`) and Neon (`aws-eu-central-1`), and the application already emits privacy-safe structured JSON metric events (`#289`). However, Cloud Logging retention still defaults to 30 days in the `global` `_Default` bucket, the five Cloud Monitoring log-based metrics and anti-flap alert policies are not yet provisioned, and GCP/Neon monthly spend guardrails are not codified in OpenTofu. Issue `#650` (Epic `#648`) codifies this observability, EU log residency, and billing-budget layer in `infra/` so `testing` (and later `prod` in `#651`) is reproducible and protected against runaway costs.

## What Changes

- Codify 14-day Cloud Logging retention (`#279` privacy guardrail) on both the `_Default` (`global`) bucket and a dedicated EU regional bucket `tempo-logs-eu` (`europe-west1`), with a custom sink routing Cloud Run service/job logs to `tempo-logs-eu` and a `_Default` exclusion preventing duplication.
- Provision all 5 Cloud Monitoring log-based metrics (`tempo.sync.pushes_accepted`, `tempo.sync.conflicts_resolved`, `tempo.sync.batches_rejected`, `tempo.db.pool.waiting`, `tempo.db.query.duration_ms`) bucket-scoped to `tempo-logs-eu`, matching `StructuredLogBackendMetrics` JSON output.
- Provision a maintainer email notification channel, parameterized multi-region uptime check + service-down alert policy, and PromQL 5xx error-rate spike alert policy with a minimum request volume floor.
- Provision a GCP monthly billing budget (`30 EUR` default cap matching the billing account currency) alerting at `17%` (~5 EUR), `50%` (15 EUR), and `100%` (30 EUR) current spend plus `100%` forecasted spend.
- Extend `infra/modules/env/` APIs and least-privilege IAM (`roles/logging.configWriter`, `roles/monitoring.admin`, `roles/serviceusage.serviceUsageConsumer`), plus out-of-band Billing Account IAM documentation (`roles/billing.viewer`, `roles/billing.costsManager`) and Neon Console quota/billing alert guidance (since `kislerdm/neon` exposes no alert resource).
- Pass `ALERT_EMAIL` and `GCP_BILLING_ACCOUNT_ID` via GitHub Secrets (`sensitive = true` in OpenTofu) in `.github/workflows/infra.yml` so personal email and billing account identifiers never enter git history or public CI logs.

## Capabilities

### New Capabilities
<!-- None — extends existing backend-cloud-infrastructure capability. -->

### Modified Capabilities
- `backend-cloud-infrastructure`: Adds requirements for OpenTofu-managed EU log residency and 14-day retention, bucket-scoped log-based metrics, parameterized anti-flap alerting policies, and GCP monthly billing budgets.

## Impact

- Affected paths: `infra/modules/env/{apis.tf,iam.tf,variables.tf,observability.tf,billing.tf,outputs.tf}`, `infra/environments/testing/{main.tf,variables.tf,outputs.tf,terraform.tfvars.example}`, `infra/README.md`, `.github/workflows/infra.yml`.
- Zero changes to `:app` or `:backend` runtime code.
- Closes the live-provisioning gap tracked in `openspec/changes/feat-289-backend-observability-alerting/tasks.md` Section 5 (archived in PR 2 after live apply and alert verification).
