# Proposal

## Why

Live inspection of `tempo-testing` (`ep-noisy-wind-bh413yd8`) revealed that Neon Serverless Postgres stayed continuously active for ~10 hours instead of auto-suspending after 5 minutes of inactivity, which at `0.25 CU` burns ~180 CU-h/month and would exhaust Neon Free's 100 CU-h/month cap in ~16 days. Two interacting defaults cause this:

1. Cloud Monitoring's 3-region `900s` uptime check (`EUROPE`, `USA_VIRGINIA`, `ASIA_PACIFIC`) hits `GET /health/live` with a maximum gap of ~8 min 49 s, preventing Cloud Run (`min_instance_count = 0`) from ever scaling to zero.
2. While the container stays alive, `:backend`'s HikariCP `7.1.0` runtime pool maintains `minimumIdle = 1` and inherits HikariCP 7's `DEFAULT_KEEPALIVE_TIME` of 2 minutes (`120_000 ms`), sending `PgConnection.isValid()` pings to Neon every 2 minutes and continuously resetting Neon's 5-minute auto-suspend timer. Even on a cold start triggered only by `/health/live`, HikariCP's default `initializationFailTimeout = 1` eagerly opens a database connection in `checkFailFast()`.

Because `testing` is used strictly on demand, periodic uptime probing is unnecessary there, and `:backend`'s runtime pool should never prevent Neon scale-to-zero in any environment.

## What Changes

- Configure `:backend`'s runtime HikariCP pool (`DatabaseConfig` and `HikariDataSourceFactory`) for serverless PostgreSQL scale-to-zero by default:
  - `minimumIdle = 0` so idle pools drain to zero open database connections.
  - `keepaliveTime = 0` (disabled) so HikariCP 7.x never sends periodic 2-minute keepalive pings that block Neon's 5-minute auto-suspend.
  - `idleTimeout = 60_000 ms` (60 s) so unused connections close cleanly well before Neon suspends, reducing stale-socket churn on resume.
  - `initializationFailTimeout = -1` (lazy startup) so a cold start that only serves `/health/live` does not wake Neon, while `GET /health/ready` continues to verify live PostgreSQL connectivity via `SELECT 1`.
- Add an `enable_uptime_check` boolean input (default `true`) to `infra/modules/env/` gating the multi-region `google_monitoring_uptime_check_config` and its paired `service_down` alert policy, and set `enable_uptime_check = false` in `infra/environments/testing/main.tf` so `testing` Cloud Run and Neon stay truly scale-to-zero when idle.
- Update operational documentation (`docs/operations/backend-observability-runbook.md` and `docs/agents/BACKEND.md`) to reflect the scale-to-zero HikariCP defaults and disabled uptime probing on `testing` (while keeping `/health/ready` uptime probing ready for `prod` in `#651`).

### Non-Goals

- Changing Neon plan tiers, CU autoscaling caps (`0.25–0.5 CU`), or Neon's 5-minute auto-suspend policy.
- Disabling the Cloud Run PromQL 5xx error-rate alert, EU Cloud Logging sink/retention, log-based metrics, or the monthly GCP billing budget on `testing`.
- Modifying `GET /health/live` or `GET /health/ready` HTTP contracts, authentication, or Flyway migration execution.
- Provisioning production (`#651`).

## Capabilities

### New Capabilities

_(None)_

### Modified Capabilities

- `backend-postgres-persistence`: Add scale-to-zero-compatible runtime connection pool defaults (`minimumIdle = 0`, `keepaliveTime = 0`, `idleTimeout = 60s`, lazy `initializationFailTimeout = -1`) so idle `:backend` instances do not keep Neon compute awake or wake it during `/health/live`-only cold starts.
- `backend-cloud-infrastructure`: Parameterize provisioning of the multi-region uptime check and service-down alert policy via `enable_uptime_check` (default `true`) and disable them on on-demand `testing` while preserving 5xx alerting, EU logging, metrics, and billing guardrails.

## Impact

- **Backend (`:backend`):** `DatabaseConfig.kt`, `HikariDataSourceFactory.kt`, and unit tests in `DatabaseConfigTest.kt`.
- **Infrastructure (`infra/`):** `infra/modules/env/variables.tf`, `infra/modules/env/observability.tf`, `infra/modules/env/outputs.tf`, and `infra/environments/testing/main.tf` (destroys 2 Cloud Monitoring resources in `tempo-backend-testing` on next OpenTofu apply: `google_monitoring_uptime_check_config.backend_health` and `google_monitoring_alert_policy.service_down`).
- **Docs:** `docs/operations/backend-observability-runbook.md` and `docs/agents/BACKEND.md`.
- **Live verification (post-merge / post-apply):** Confirm `tofu plan` / `tofu apply` removes the testing uptime check, redeploy `:backend` to `testing`, and verify Neon `ep-noisy-wind-bh413yd8` transitions to `idle` (suspended) after 5 minutes of inactivity.
