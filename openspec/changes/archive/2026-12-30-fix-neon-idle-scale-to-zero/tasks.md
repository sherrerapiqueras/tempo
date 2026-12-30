# Tasks

## 1. Backend Scale-to-Zero HikariCP Pool Configuration

- [x] 1.1 Update `DatabaseConfig` (`backend/src/main/kotlin/com/mandrecode/tempo/backend/core/db/DatabaseConfig.kt`) with scale-to-zero defaults (`DEFAULT_MINIMUM_IDLE = 0`, `DEFAULT_IDLE_TIMEOUT_MS = 60_000L`, `DEFAULT_KEEPALIVE_TIME_MS = 0L`, `DEFAULT_INITIALIZATION_FAIL_TIMEOUT_MS = -1L`), add `keepaliveTimeMs` and `initializationFailTimeoutMs` properties with validation (`keepaliveTimeMs >= 0L`, `initializationFailTimeoutMs >= -1L`), and wire them in `HikariDataSourceFactory` (`buildRuntimeHikariConfig` and explicit `keepaliveTime = 0L` in `buildMigratorHikariConfig`). Verify compilation with `./gradlew :backend:compileKotlin`.
- [x] 1.2 Extend `DatabaseConfigTest` (`backend/src/test/kotlin/com/mandrecode/tempo/backend/core/db/DatabaseConfigTest.kt`) to assert the scale-to-zero defaults (`minimumIdle == 0`, `idleTimeout == 60_000L`, `keepaliveTime == 0L`, `initializationFailTimeout == -1L`), validation rejection of negative `keepaliveTimeMs` and `< -1L` `initializationFailTimeoutMs`, and lazy `HikariDataSourceFactory.createRuntimeDataSource` initialization against an unreachable JDBC URL without opening a startup connection. Verify with `./gradlew :backend:test --tests "com.mandrecode.tempo.backend.core.db.DatabaseConfigTest"`.
- [x] 1.3 Document the scale-to-zero HikariCP pool defaults in `docs/agents/BACKEND.md` and verify the wording matches `DatabaseConfig.kt` and `HikariDataSourceFactory.kt`.

## 2. Disable Testing Uptime Check in OpenTofu

- [x] 2.1 Add `variable "enable_uptime_check"` (`type = bool`, `default = true`) to `infra/modules/env/variables.tf`, gate `google_monitoring_uptime_check_config.backend_health` and `google_monitoring_alert_policy.service_down` with `count = var.enable_uptime_check ? 1 : 0` in `infra/modules/env/observability.tf`, and make `output "uptime_check_id"` conditional (`null` when disabled) in `infra/modules/env/outputs.tf`. Verify with `tofu fmt -check -recursive infra` and `tofu -chdir=infra/environments/testing validate`.
- [x] 2.2 Set `enable_uptime_check = false` in `infra/environments/testing/main.tf` (removing the obsolete testing `uptime_check_*` overrides and documenting that `testing` is on-demand while `prod` enables `/health/ready` probing in `#651`). Verify with `tofu fmt -check -recursive infra` and `TF_VAR_state_passphrase="ci-validate-only-not-for-state-0000" tofu -chdir=infra/environments/testing init -backend=false && TF_VAR_state_passphrase="ci-validate-only-not-for-state-0000" tofu -chdir=infra/environments/testing validate`.
- [x] 2.3 Update `docs/operations/backend-observability-runbook.md` to document that `testing` sets `enable_uptime_check = false` (on-demand environment, zero periodic probes so Cloud Run and Neon scale to zero) while `prod` (`#651`) enables `GET /health/ready` uptime monitoring. Verify references match `infra/modules/env/observability.tf` and `infra/environments/testing/main.tf`.

## 3. Cross-Cutting Verification

- [x] 3.1 Run full `:backend` quality gates: `./gradlew :backend:ktlintFormat :backend:ktlintCheck :backend:detekt :backend:build :backend:koverVerify` (confirming zero detekt baseline, passing unit/integration tests, and >= 80% line / >= 70% branch coverage).
- [x] 3.2 Run `openspec validate fix-neon-idle-scale-to-zero --strict` and `tofu fmt -check -recursive infra` + `tofu -chdir=infra/environments/testing validate` and confirm all checks pass cleanly.

## Workflow follow-up

- Archive `fix-neon-idle-scale-to-zero` via `openspec-archive-change` in the same PR once implementation and verification tasks are complete.
- After merging to `main`, run `.github/workflows/infra.yml` (`apply-testing`) so OpenTofu destroys the testing uptime check and `service_down` alert policy, allow `.github/workflows/deploy-backend.yml` to roll out the new `:backend` revision, and verify in Neon (`list_postgres_endpoints` / `list_operations`) that `ep-noisy-wind-bh413yd8` auto-suspends after 5 minutes of inactivity.
