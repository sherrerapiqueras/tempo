# Tasks

## 1. Dependencies & Local PostgreSQL Stack

- [x] 1.1 Add Exposed v1 (`exposed-core`, `exposed-jdbc`, `exposed-json`, `exposed-kotlin-datetime`), HikariCP, PostgreSQL JDBC driver, Flyway (`flyway-core`, `flyway-database-postgresql`), and Testcontainers 2.x (`testcontainers-bom`, `testcontainers-postgresql`, `testcontainers-junit-jupiter`) to `gradle/libs.versions.toml` and `backend/build.gradle.kts`, and verify `:backend:compileKotlin` and `:backend:compileTestKotlin` resolve cleanly.
- [x] 1.2 Add root `docker-compose.yml` (`postgres:17-alpine`) and `docker/postgres/init/01-init-roles.sql` creating the restricted `tempo_app` (`NOBYPASSRLS`) role alongside `tempo_migrator`, and verify compose configuration syntax and SQL validity.

## 2. Flyway Schema Migrations & Local-Only Seed Loader

- [x] 2.1 Add `backend/src/main/resources/db/migration/V1__create_accounts_and_devices.sql` creating `app_current_account_id()`, `accounts`, `devices`, `idx_devices_account_id`, `ENABLE` + `FORCE ROW LEVEL SECURITY` policies, and least-privilege grants for `tempo_app`.
- [x] 2.2 Add `backend/src/main/resources/db/seed/dev_seed.sql`, `DatabaseEnvironment`, `DatabaseMigrator`, and `DevSeedLoader` under `core/db/`, with unit tests verifying local-only startup gating (`TEMPO_ENV=local`) and strict refusal in `testing`/`production`/unset environments.

## 3. Core Database Infrastructure & Health Check

- [x] 3.1 Implement `DatabaseConfig` (with secret redaction in `toString()`), `HikariDataSourceFactory`, `DatabaseBootstrap`, `ExposedColumnTypes` (`TIMESTAMPTZ` ↔ `kotlin.time.Instant`), `DatabaseClient` / `PostgresDatabaseClient` (`inAccountTransaction` with transaction-local `set_config` and explicit `inSystemTransaction`), and `DatabaseHealthCheck` (`SELECT 1`) under `core/db/`, with unit tests verifying config validation, secret redaction, `TIMESTAMPTZ` conversion, and health check behavior.

## 4. Accounts & Devices Feature Slice

- [x] 4.1 Implement `Account`, `Device`, `AccountsTable`, `DevicesTable`, `AccountRepository`, `DeviceRepository`, `PostgresAccountRepository`, and `PostgresDeviceRepository` under `features/accounts/` with zero `java.time` imports, verified via unit validation tests and compiled Testcontainers CRUD integration tests.

## 5. Real-PostgreSQL Integration Harness & Documentation

- [x] 5.1 Implement `PostgresTestHarness` (Testcontainers `postgres:17-alpine` with `tempo_migrator` + `tempo_app` roles), `FlywayMigrationIntegrationTest`, `AccountsAndDevicesCrudIntegrationTest`, and `RowLevelSecurityIsolationIntegrationTest` (covering cross-account `SELECT`/`INSERT`/`UPDATE`/`DELETE`, unset context, and pooled connection cleanup), and verify `:backend:compileTestKotlin` succeeds with zero silent Docker skipping.
- [x] 5.2 Execute live Testcontainers PostgreSQL 17 integration tests (`./gradlew :backend:build`) in a Docker-enabled environment (Ubuntu GitHub Actions CI run `50920734396`) and verify all 8 integration tests and `:backend:koverVerify` pass against real `postgres:17-alpine`.
- [x] 5.3 Update `docs/agents/BACKEND.md` with the `#286` PostgreSQL access layer, RLS multi-tenancy rules, Flyway workflow, local seeding rules, and `docker compose up` instructions, and verify all referenced paths and commands match the codebase.

## 6. Quality Gates & Validation

- [x] 6.1 Run `openspec validate feat-286-postgres-schema-migrations --strict`, `.\gradlew.bat ktlintFormat`, `.\gradlew.bat :backend:ktlintCheck :backend:detekt :backend:compileKotlin :backend:compileTestKotlin`, and all `:backend` unit tests, ensuring zero detekt findings (no baseline) and green checks.

## Workflow follow-up

- Archive `feat-286-postgres-schema-migrations` with `openspec-archive-change` once task 5.2 (live Testcontainers PostgreSQL 17 execution in Docker-enabled CI) passes on the PR.
- Hand off to `@verifier` on branch `feat/286-postgres-schema-migrations`.
