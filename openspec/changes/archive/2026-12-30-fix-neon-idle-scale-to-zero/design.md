# Design

## Context

See `proposal.md` for live findings on `tempo-testing` (`ep-noisy-wind-bh413yd8`) and motivation.

Two independent layers currently collaborate to prevent scale-to-zero:

- **Backend pool (`backend/src/main/kotlin/com/mandrecode/tempo/backend/core/db/`):**
  - `DatabaseConfig` defaults to `minimumIdle = 1`, `idleTimeoutMs = 300_000L` (5 min), `maxLifetimeMs = 1_800_000L` (30 min), and does not expose `keepaliveTimeMs` or `initializationFailTimeoutMs`.
  - `HikariDataSourceFactory` uses HikariCP `7.1.0`, whose `HikariConfig.DEFAULT_KEEPALIVE_TIME` is `2 minutes` (`120_000L` ms) and whose default `initializationFailTimeout` is `1 ms` (causing `HikariPool.checkFailFast()` to eagerly open a database connection during constructor execution even when `minimumIdle = 0`).
  - `HikariDataSourceFactory.buildMigratorHikariConfig` already uses `minimumIdle = 0`, and should also set `keepaliveTime = 0L` explicitly for consistency.
- **Infrastructure (`infra/modules/env/` and `infra/environments/testing/`):**
  - `observability.tf` unconditionally creates `google_monitoring_uptime_check_config.backend_health` (probing from `EUROPE`, `USA_VIRGINIA`, `ASIA_PACIFIC`) and `google_monitoring_alert_policy.service_down`.
  - Even with `period = "900s"` on `testing`, 3 staggered regions produce HTTP traffic every ~2–9 minutes, keeping Cloud Run warm indefinitely (Cloud Run idle scale-down is ~15 minutes).

## Goals / Non-Goals

**Goals:**
- Ensure an idle `:backend` Cloud Run instance never prevents Neon Serverless Postgres from auto-suspending after 5 minutes, even if the container stays warm due to non-database traffic (e.g., `/health/live`).
- Ensure a cold start serving only `/health/live` does not wake Neon.
- Allow on-demand environments (`testing`) to disable synthetic Cloud Monitoring uptime checks completely via a single module boolean (`enable_uptime_check = false`) while keeping `enable_uptime_check = true` as the default for `prod` (`#651`).
- Preserve zero detekt baseline in `:backend` and clean OpenTofu validation/drift behavior.

**Non-Goals:**
- Adding new environment variables for HikariCP timing tuning unless needed (typed `DatabaseConfig` defaults with constructor parameters keep configuration simple and testable without expanding the deployment env surface).
- Changing Neon's auto-suspend timeout or autoscaling CU limits.
- Removing the PromQL 5xx error-rate alert (`high_error_rate`), EU log routing, log-based metrics, or the billing budget from `testing`.

## Decisions

### 1. Scale-to-zero HikariCP defaults in `DatabaseConfig` and `HikariDataSourceFactory`

Set the following defaults on `DatabaseConfig` and wire them in `HikariDataSourceFactory.buildRuntimeHikariConfig`:

- `DEFAULT_MINIMUM_IDLE = 0` (was `1`): allows HikariCP to evict all idle connections when no DB queries are executing.
- `DEFAULT_IDLE_TIMEOUT_MS = 60_000L` (was `300_000L`): closes unused connections after 60 s (plus HikariCP's ~30 s housekeeper jitter, so ~60–90 s total) — well before Neon's 5-minute auto-suspend so PgBouncer/Postgres holds zero idle application sockets when suspending and clients avoid stale sockets after resume.
- `DEFAULT_KEEPALIVE_TIME_MS = 0L`: explicitly disables HikariCP 7.1.0's 2-minute default `keepaliveTime`, eliminating the `PgConnection.isValid()` pings that continuously reset Neon's auto-suspend timer.
- `DEFAULT_INITIALIZATION_FAIL_TIMEOUT_MS = -1L`: skips `HikariPool.checkFailFast()`'s eager startup connection so instantiating `HikariDataSource` during container boot does not wake Neon. Real DB connectivity is still verified immediately on the first DB call, on `GET /health/ready` (`SELECT 1`), and during `deploy-backend.yml`'s post-deploy `/health/ready` smoke probe.

Validation in `DatabaseConfig.init`:
- `require(keepaliveTimeMs >= 0L)` (allowing `0L` to disable; note HikariCP itself enforces `>= 30_000L` if non-zero and disables lower values).
- `initializationFailTimeoutMs` accepts `-1L` (no fail-fast), `0L`, or positive milliseconds (`require(initializationFailTimeoutMs >= -1L)`).
- `fromEnv` passes `minimumIdle = minOf(DEFAULT_MINIMUM_IDLE, maxPoolSize)` (which evaluates to `0` while keeping the `<= maxPoolSize` invariant intact).

**Alternatives considered:**
- *Keeping `minimumIdle = 1` with `keepaliveTime = 0`*: rejected because HikariCP's `maxLifetime` (30 min) still cycles and wakes Neon every 30 minutes, and an open idle connection at startup wakes Neon on every cold start.
- *Increasing `keepaliveTime` to > 5 minutes (e.g., 10 min)*: rejected because any periodic keepalive wakes Neon on a fixed schedule (burning ~5 min of compute per wake cycle) and fights scale-to-zero.
- *Only disabling the uptime check without fixing HikariCP*: rejected because any sporadic request (or future `prod` traffic / `/health/live` traffic) that leaves a Cloud Run instance warm for > 5 min would still keep Neon awake via HikariCP's 2-minute keepalive, and any `/health/live` cold start would still wake Neon eagerly.

### 2. Toggleable uptime check in `infra/modules/env/` (`enable_uptime_check`)

Add `variable "enable_uptime_check"` (`type = bool`, `default = true`) to `infra/modules/env/variables.tf` and gate both resources in `infra/modules/env/observability.tf` with `count = var.enable_uptime_check ? 1 : 0`:

- `google_monitoring_uptime_check_config.backend_health`
- `google_monitoring_alert_policy.service_down` (referencing `google_monitoring_uptime_check_config.backend_health[0].uptime_check_id`)

Update `infra/modules/env/outputs.tf` so `uptime_check_id` returns `var.enable_uptime_check ? google_monitoring_uptime_check_config.backend_health[0].uptime_check_id : null`.

In `infra/environments/testing/main.tf`, set `enable_uptime_check = false` and drop the testing-only `uptime_check_*` overrides that were previously trying to mitigate Neon wakeups via `900s` `/health/live` probing.

**Alternatives considered:**
- *Reducing uptime check regions from 3 to 1 on `testing`*: rejected because `service_down` requires `>= 2` failing regions (anti-flap) and even 1 region every 15 minutes still prevents or continually interrupts Cloud Run scale-to-zero for an on-demand testing environment.
- *Removing uptime check resources from `infra/modules/env/` altogether*: rejected because `prod` (`#651`) needs the multi-region `/health/ready` uptime check and anti-flap alert policy out of the box via the same reusable module.

## Risks / Trade-offs

- **[Risk] First database query after idle/cold start pays TCP/TLS + PgBouncer connection setup latency (~50–150 ms, plus Neon cold start ~0.5–1.5 s if suspended)** → Mitigation: Acceptable and already budgeted in `READINESS_TIMEOUT_MS = 2000` and Cloud Run request timeouts (`60s`); Neon scale-to-zero inherently incurs cold-start latency when suspended.
- **[Risk] Misconfigured `DATABASE_URL` credentials are not caught during `HikariDataSource` construction when `initializationFailTimeout = -1`** → Mitigation: `AppConfig` and `DatabaseConfig` still validate URL format/presence fail-fast at startup, `deploy-backend.yml` runs pre-deploy Flyway migrations and probes `GET /health/ready` (which executes `SELECT 1`) immediately after every Cloud Run rollout, and any bad revision fails the deploy verification step.
- **[Risk] Adding `count` to `google_monitoring_uptime_check_config.backend_health` and `google_monitoring_alert_policy.service_down` changes resource addresses when `enable_uptime_check = true`** → Mitigation: On `testing` (`enable_uptime_check = false`), OpenTofu cleanly destroys the two existing resources (exact desired state). Production (`#651`) has not been provisioned yet, so there is no existing prod state to migrate.
- **[Risk] No synthetic uptime alert on `testing`** → Mitigation: `testing` is used on demand; `deploy-backend.yml` verifies `/health/live` and `/health/ready` on every deploy, and the PromQL 5xx error-rate alert (`high_error_rate`) remains active whenever `testing` receives real traffic.

## Migration Plan

1. Merge the PR containing the `:backend` HikariCP changes, `infra/` OpenTofu changes, and runbook/doc updates.
2. `.github/workflows/deploy-backend.yml` automatically builds and deploys the updated `:backend` revision to `tempo-backend-testing` and verifies `/health/live` and `/health/ready`.
3. Run `.github/workflows/infra.yml` (`apply-testing`) to apply the OpenTofu plan, destroying `google_monitoring_uptime_check_config.backend_health` and `google_monitoring_alert_policy.service_down` on `tempo-backend-testing`.
4. After 6+ minutes of zero manual requests to `tempo-backend-testing`, verify via Neon (`list_postgres_endpoints` / `list_operations`) that `ep-noisy-wind-bh413yd8` transitions to `idle` (`suspend_compute`) and stays suspended, and verify Cloud Run scales to 0 instances after ~15 minutes.
5. **Rollback:** Revert the PR (re-enables `enable_uptime_check` and restores previous `DatabaseConfig` defaults) or shift Cloud Run traffic back to the previous revision.
