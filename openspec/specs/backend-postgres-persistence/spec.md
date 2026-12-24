# backend-postgres-persistence Specification

## Purpose

Defines the migration-managed PostgreSQL persistence layer, structural Row-Level Security (RLS) multi-tenancy, local-gated auto-migration and seeding, local PostgreSQL Compose stack, and real-PostgreSQL integration test harness for `:backend`.

## Requirements

### Requirement: Migration-managed foundational PostgreSQL schema
The `:backend` module SHALL manage its PostgreSQL schema exclusively through versioned Flyway SQL migrations stored under `backend/src/main/resources/db/migration/`, using `UUID` primary keys, `TIMESTAMPTZ` timestamp columns, and explicit `NOT NULL` ownership foreign keys (`account_id`) on tenant-owned tables, including `accounts`, `devices` (with refresh-token rotation columns), `linked_identities`, and narrow `SECURITY DEFINER` account-resolution and merge helpers owned by `tempo_migrator`.

#### Scenario: Applying migrations to an empty PostgreSQL database
- **WHEN** Flyway migrations run against an empty PostgreSQL 17 database using the privileged migration role (`tempo_migrator`)
- **THEN** `V1` creates `accounts`, `devices`, `devices(account_id)` index, `app_current_account_id()`, and least-privilege grants for `tempo_app`, `V2__add_device_token_rotation.sql` adds nullable `previous_refresh_token_hash TEXT` and `previous_refresh_token_expires_at TIMESTAMPTZ` columns to `devices`, and `V3__create_linked_identities.sql` creates `linked_identities` with `ENABLE` + `FORCE ROW LEVEL SECURITY`, `UNIQUE (provider, provider_subject)`, `UNIQUE (account_id, provider)`, DML grants to `tempo_app`, and narrow `SECURITY DEFINER` functions `resolve_account_by_linked_identity` and `merge_account_core` with `SET search_path = public`

#### Scenario: Re-running migrations on an already-migrated database
- **WHEN** Flyway migrations run again against an already-migrated database
- **THEN** migration validation succeeds with zero pending migrations applied and existing rows remain intact

### Requirement: Structural multi-tenant Row-Level Security isolation
Every tenant-owned PostgreSQL table (`accounts`, `devices`) SHALL have both `ENABLE ROW LEVEL SECURITY` and `FORCE ROW LEVEL SECURITY` enabled with policies bound to the transaction-local setting `app.current_account_id` (`set_config('app.current_account_id', ?, true)`), and runtime application queries SHALL execute under a restricted `tempo_app` database role configured with `NOBYPASSRLS` and least-privilege DML grants.

#### Scenario: Account-scoped transaction isolates reads, updates, and deletes
- **WHEN** Account A and Account B each own rows in `accounts` and `devices`, and a query executes inside `inAccountTransaction(accountA)` under `tempo_app` without a `WHERE` clause
- **THEN** `SELECT` returns only Account A's rows, `UPDATE` modifies only Account A's rows, and `DELETE` removes only Account A's rows, leaving Account B's rows untouched

#### Scenario: Cross-account writes are rejected by RLS
- **WHEN** code running inside `inAccountTransaction(accountA)` under `tempo_app` attempts to `INSERT` a `devices` row with `account_id = accountB` or `UPDATE` an existing row's `account_id` to `accountB`
- **THEN** PostgreSQL rejects the statement with an RLS policy violation error

#### Scenario: Queries without an account context return zero tenant rows
- **WHEN** an unqualified `SELECT`, `UPDATE`, or `DELETE` runs under `tempo_app` without `app.current_account_id` set (including inside `inSystemTransaction` or after a pooled connection finishes a previous `inAccountTransaction`)
- **THEN** zero tenant rows are returned or modified, proving transaction-local scoping (`is_local = true`) does not leak across pooled connections

### Requirement: Typed transaction runners and readiness health check
The `:backend` persistence layer SHALL expose a typed `DatabaseClient` under `core/db/` providing `inAccountTransaction(accountId)` for tenant-scoped operations and an explicit `inSystemTransaction` for unauthenticated flows (such as account creation and database health checks), plus a `DatabaseHealthCheck` (`SELECT 1`) ready for `/health/ready` readiness probing.

#### Scenario: Creating and managing accounts and devices via repositories
- **WHEN** `AccountRepository` creates an account (in `inSystemTransaction`) and `DeviceRepository` registers, lists, updates, and deletes devices (in `inAccountTransaction(accountId)`)
- **THEN** all operations succeed under `tempo_app`, use `kotlin.time.Instant` for timestamps without `java.time` in feature logic, and hard-deleting an account cascades deletion to its owned devices

#### Scenario: Readiness health check reports PostgreSQL availability
- **WHEN** `DatabaseHealthCheck.isReady()` executes `SELECT 1`
- **THEN** it returns `true` when PostgreSQL responds normally and returns `false` when the database is unreachable or throws `SQLException` (while propagating coroutine cancellation)

### Requirement: Local-only startup auto-migration and fixture seeding
Automatic Flyway migration on service startup and local fixture seeding SHALL execute ONLY when `TEMPO_ENV=local`. In `testing`, `production`, or when `TEMPO_ENV` is unset, startup auto-migration SHALL be skipped and local seeding SHALL be refused.

#### Scenario: Startup auto-migration and seeding in local
- **WHEN** startup bootstrap runs with `TEMPO_ENV=local`
- **THEN** Flyway applies versioned migrations from `db/migration` and the idempotent seed loader inserts deterministic local fixture rows from `db/seed`

#### Scenario: Startup auto-migration and seeding blocked outside local
- **WHEN** `TEMPO_ENV` is `testing`, `production`, or unset
- **THEN** startup auto-migration performs no migration, `seedOnStartupIfLocal` performs no seeding, and invoking `DevSeedLoader.seedForLocal` directly throws `IllegalStateException`

### Requirement: One-command local PostgreSQL stack and Testcontainers harness
The repository SHALL provide a root `docker-compose.yml` running `postgres:17-alpine` with an initialization script that creates `tempo_app` (`NOBYPASSRLS`) alongside `tempo_migrator`, and `:backend` SHALL test migrations, repository CRUD, and RLS isolation against real PostgreSQL 17 via Testcontainers (never an in-memory database substitute).

#### Scenario: Local developer boots PostgreSQL with Docker Compose
- **WHEN** a developer runs `docker compose up -d` at the repository root
- **THEN** a healthy PostgreSQL 17 instance starts with both `tempo_migrator` and restricted `tempo_app` (`NOBYPASSRLS`) roles ready for local `:backend` runs

#### Scenario: Integration tests verify real PostgreSQL behavior
- **WHEN** the `:backend` Testcontainers integration test suite executes against a Docker-backed `postgres:17-alpine` container
- **THEN** Flyway empty-DB migration, roll-forward idempotency, `accounts`/`devices` CRUD, connection-pool context reset, and cross-account RLS isolation all pass against real PostgreSQL
