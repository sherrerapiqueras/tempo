# Spec Delta

## MODIFIED Requirements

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
