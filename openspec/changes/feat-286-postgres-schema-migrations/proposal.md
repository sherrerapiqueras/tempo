# Proposal

## Why

GitHub issue #286 (part of Epic #273) gives `:backend` a real PostgreSQL persistence foundation with migration-managed schema, defense-in-depth multi-tenant isolation, a one-command local development database stack, and a real-PostgreSQL integration test harness. Establishing structural multi-tenancy (PostgreSQL Row-Level Security + least-privilege runtime role + transaction-scoped tenant binding) now—before sync entities and feature queries proliferate—prevents accidental cross-account data leaks by construction rather than relying on developers remembering `WHERE account_id = ?` on every query.

Synced entity tables (`categories`, `tasks`, `task_sections`, `tombstones`) depend on the OpenAPI sync contract still being finalized in #31. Scaffolding the foundational `accounts` and `devices` tables, schema conventions, Flyway workflow, and RLS enforcement harness now unblocks Epic #273 end-to-end without blocking on #31; synced tables will land in a follow-up migration once #31 is locked.

## What Changes

- Add PostgreSQL persistence dependencies to `gradle/libs.versions.toml` and `backend/build.gradle.kts`: Exposed v1 SQL DSL (`exposed-core`, `exposed-jdbc`, `exposed-json`, `exposed-kotlin-datetime`), HikariCP, PostgreSQL JDBC driver, Flyway (`flyway-core`, `flyway-database-postgresql`), and Testcontainers 2.x (`testcontainers-bom`, `testcontainers-postgresql`, `testcontainers-junit-jupiter`).
- Add Flyway SQL migration `V1__create_accounts_and_devices.sql` under `backend/src/main/resources/db/migration/` establishing `UUID` PKs, `TIMESTAMPTZ` columns, `NOT NULL` ownership foreign keys, `app_current_account_id()` helper, `ENABLE` + `FORCE ROW LEVEL SECURITY` policies on `accounts` and `devices`, and least-privilege DML grants for the `tempo_app` runtime role.
- Add dev-only idempotent seed fixture SQL (`backend/src/main/resources/db/seed/dev_seed.sql`) and a strictly environment-gated `DevSeedLoader` + `DatabaseMigrator` that only auto-apply migrations and seed data when `TEMPO_ENV=development`.
- Add `core/db/` infrastructure in `:backend`: secret-safe `DatabaseConfig`, `DatabaseEnvironment`, `HikariDataSourceFactory`, `DatabaseMigrator`, `DevSeedLoader`, `DatabaseBootstrap`, `DatabaseClient` / `PostgresDatabaseClient` with `inAccountTransaction(accountId)` (transaction-local `set_config(..., true)` compatible with Neon PgBouncer transaction pooling) and explicit `inSystemTransaction`, custom `TIMESTAMPTZ` ↔ `kotlin.time.Instant` Exposed column support, and `DatabaseHealthCheck` (`SELECT 1`) ready for #287's `/health/ready` probe.
- Add `features/accounts/` domain models (`Account`, `Device`), Exposed tables (`AccountsTable`, `DevicesTable`), repository interfaces, and PostgreSQL implementations (`PostgresAccountRepository`, `PostgresDeviceRepository`).
- Add a one-command local PostgreSQL 17 development stack at repo root (`docker-compose.yml` + `docker/postgres/init/01-init-roles.sql`) provisioning separate `tempo_migrator` and `tempo_app` (`NOBYPASSRLS`) roles.
- Add unit tests for environment/config/gating/health-check behavior and Testcontainers PostgreSQL 17 integration tests verifying Flyway migrations from empty + idempotency, `accounts`/`devices` CRUD, connection-pool tenant context cleanup, and structural cross-account RLS isolation.
- Update `docs/agents/BACKEND.md` with the `#286` Postgres access layer, RLS multi-tenancy rules, Flyway migration workflow, and `docker-compose up` local dev guide.

### Non-Goals

- Synced entity tables (`categories`, `tasks`, `task_sections`, `tombstones`) — deferred until #31 locks the OpenAPI sync contract.
- Modifying `.github/workflows/ci.yml` or `release-please-config.json` (owned by #285) or `core/config/`, RFC 9457 error handling, and `CallId` (owned by #287).
- Using H2 or any in-memory database substitute for persistence tests.

## Capabilities

### New Capabilities

- `backend-postgres-persistence`: Migration-managed PostgreSQL persistence layer, structural Row-Level Security multi-tenancy, development-gated auto-migration/seeding, local Docker Compose Postgres stack, and real-Postgres Testcontainers verification harness for `:backend`.

### Modified Capabilities

- `backend-service-runtime`: Expand `docs/agents/BACKEND.md` documentation requirements to include the PostgreSQL access layer, RLS conventions, Flyway workflow, and local Compose instructions.

## Impact

- Affected modules: `:backend` only (`:app` and `:benchmark` untouched; zero Android dependencies introduced).
- Shared files touched: `gradle/libs.versions.toml`, root `docker-compose.yml`, `docker/postgres/init/01-init-roles.sql`, `docs/agents/BACKEND.md`.
- Readiness handoff: `DatabaseHealthCheck.isReady()` is designed for direct wiring into #287's `GET /health/ready` probe.
