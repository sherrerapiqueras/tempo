## 1. OpenTofu Implementation (PR 1)

- [x] 1.1 Enable `logging.googleapis.com`, `monitoring.googleapis.com`, and `billingbudgets.googleapis.com` in `infra/modules/env/apis.tf`
- [x] 1.2 Add least-privilege IAM roles (`roles/logging.configWriter`, `roles/monitoring.admin`, `roles/serviceusage.serviceUsageConsumer`) in `infra/modules/env/iam.tf` and document out-of-band Billing Account IAM
- [x] 1.3 Add validated module inputs (including sensitive `alert_email` and `billing_account_id`, retention, uptime check parameters, and budget settings) in `infra/modules/env/variables.tf`
- [x] 1.4 Create `infra/modules/env/observability.tf` with `_Default` + `tempo-logs-eu` 14-day retention, Cloud Run EU sink + `_Default` exclusion, all 5 bucket-scoped log-based metrics, email notification channel, parameterized multi-region uptime check, service-down alert, and PromQL 5xx alert with volume floor
- [x] 1.5 Create `infra/modules/env/billing.tf` with project-scoped monthly `google_billing_budget` (`30 EUR`, `17%/50%/100%` current + `100%` forecasted)
- [x] 1.6 Wire outputs, `provider "google"` quota project override, and testing defaults (`GET /health/live` every `900s`, `EUR` currency) in `infra/environments/testing/` and update `infra/README.md` and `.github/workflows/infra.yml`

## 2. Bootstrap & PR 1 Verification

- [x] 2.1 Enable the 3 APIs, grant out-of-band Billing Account IAM (`roles/billing.viewer`, `roles/billing.costsManager`), and pre-grant the new project IAM roles on `tempo-backend-testing`
- [x] 2.2 Set GitHub repo secrets `ALERT_EMAIL` and `GCP_BILLING_ACCOUNT_ID`
- [x] 2.3 Run `tofu fmt`, offline `tofu validate`, `openspec validate chore-650-observability-billing-budgets --strict`, and `scripts/ci/test-classify-changed-paths.sh`
- [x] 2.4 Open PR 1, verify CI `Infra` (`validate` + live `plan-testing`) shows clean additions with 0 destroys and 0 unexpected drift, and complete Review Loop

## 3. Live Apply, Alert Verification & Archive (Phase 2 / PR 2)

- [x] 3.1 Merge PR 1 and trigger protected `workflow_dispatch` `apply-testing` on `main`
- [x] 3.2 Configure Neon Console quota/billing alerts on `mandrecode` / `tempo-testing` (confirmed Neon Free enforces `$0` hard caps with automatic quota emails; custom Launch spend alerts tracked in `#651`)
- [x] 3.3 Verify live 14-day EU log retention, EU sink routing, all 5 log-based metrics, passing uptime check, active alert policies, billing budget, and live email alert delivery on `testing`
- [x] 3.4 Update `docs/operations/backend-observability-runbook.md` with OpenTofu source-of-truth and testing verification results, complete Section 5 of `feat-289-backend-observability-alerting/tasks.md`, and archive both `feat-289-backend-observability-alerting` and `chore-650-observability-billing-budgets`
