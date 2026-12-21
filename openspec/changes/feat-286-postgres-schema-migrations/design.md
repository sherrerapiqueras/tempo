# Design

## Context

See `proposal.md` for motivation and scope (#286, Epic #273).

`:backend` is a plain-JVM JDK 25 LTS Ktor 3.6.3 modular monolith using Kotlin 2.5.0, `kotlinx-datetime` (`0.8.0-0.6.x-compat`), zero-baseline detekt, and ktlint (`android = false`). Production and staging will run on Google Cloud Run (`europe-west1`) backed by Neon Serverless Postgres (`eu-central-1`) via PgBouncer transaction pooling (`docs/design/backend-hosting.md`). Synced entity tables depend on the OpenAPI contract in #31, so this change establishes the foundational `accounts` and `devices` tables, schema conventions, Flyway workflow, RLS multi-tenancy harness, local Postgres Compose stack, and Testcontainers suite.

Parallel Wave 1 changes own `.github/workflows/ci.yml` / `release-please-config.json` (#285) and `core/config/` / RFC 9457 error handling / `CallId` (#287), so `#286` isolates its database configuration and bootstrap under `core/db/` and keeps `DatabaseHealthCheck.isReady(): Boolean` directly compatible with #287's `/health/ready` `ReadinessCheck` interface.

## Goals / Non-Goals

**Goals:**
- Enforce cross-account isolation structurally inside PostgreSQL via `ENABLE` + `FORCE ROW LEVEL SECURITY`, separate `tempo_migrator` vs `tempo_app` (`NOBYPASSRLS`) roles, and transaction-local `set_config('app.current_account_id', ?, true)` compatible with PgBouncer transaction pooling.
- Provide compile-time typed transaction scopes (`AccountTransactionScope` vs `SystemTransactionScope`) via `DatabaseClient` so tenant-scoped repositories cannot execute outside an account transaction.
- Keep `features/accounts/` completely free of `java.time` imports by mapping PostgreSQL `TIMESTAMPTZ` cleanly to `kotlin.time.Instant` in `core/db/`.
- Ensure startup auto-migration and dev fixture seeding can never execute outside `TEMPO_ENV=development`.
- Verify all persistence, migration, pooling, and RLS guarantees against real `postgres:17-alpine` via Testcontainers 2.x (zero in-memory substitutes).

**Non-Goals:**
- Adding synced entity tables (`categories`, `tasks`, `task_sections`, `tombstones`) before #31 locks the sync contract.
- Adding runtime DI frameworks or modifying `:app` / `:benchmark`.
- Adding auth endpoints, JWT issuance, or HTTP routes for accounts/devices (covered in #290).

## Decisions

### 1. Strict uniform RLS policy with zero bypass GUCs
- **Decision:** Both `accounts` and `devices` enable and force RLS with uniform policies bound solely to `app_current_account_id()` (`NULLIF(current_setting('app.current_account_id', true), '')::UUID`):
  - `accounts`: `USING (id = app_current_account_id()) WITH CHECK (id = app_current_account_id())`
  - `devices`: `USING (account_id = app_current_account_id()) WITH CHECK (account_id = app_current_account_id())`
- **Why `NULLIF(..., '')`:** In PostgreSQL, after a transaction using `set_config('app.x', 'v', true)` ends, subsequent transactions on the same connection observe `''` (empty string) rather than `NULL` from `current_setting('app.x', true)`. `NULLIF(..., '')` converts both unset and reset states to `NULL`, preventing UUID cast errors and guaranteeing zero visible rows without an active account scope.
- **Unauthenticated account creation inside `inSystemTransaction`:** Rather than adding an `app.bypass_rls` GUC that could weaken isolation, `PostgresAccountRepository.create` executes inside `inSystemTransaction`, binds `set_config('app.current_account_id', newAccountId.toString(), true)` locally for the freshly minted UUID, inserts the row (satisfying both `WITH CHECK` and `RETURNING`'s `SELECT` policy), and immediately resets `app.current_account_id` back to `''` on the success path (on failure the transaction rolls back and `is_local = true` discards the setting automatically).
- **Alternative considered:** Adding an `app.system_context = 'true'` policy clause on `accounts`. Rejected because Exposed's `INSERT ... RETURNING` also evaluates `FOR SELECT` policies, and avoiding bypass GUCs keeps every table's RLS policy minimal and auditable.

### 2. Separate privileged migrator vs restricted runtime role
- **Decision:** `tempo_migrator` owns the schema and runs Flyway migrations over a direct (unpooled) connection; `tempo_app` (`LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS`) runs all Ktor runtime queries with explicit table-level `SELECT, INSERT, UPDATE, DELETE` grants only (no DDL, no access to `flyway_schema_history`).
- **Local dev initialization:** Root `docker-compose.yml` mounts `docker/postgres/init/01-init-roles.sql` (pure SQL rather than `.sh` to avoid Windows CRLF issues in Alpine containers) creating `tempo_app` with `NOBYPASSRLS`.

### 3. Exposed v1 SQL DSL + HikariCP + `Dispatchers.IO`
- **Decision:** Use Exposed `1.6.2` (`org.jetbrains.exposed.v1.*`: `exposed-core`, `exposed-jdbc`, `exposed-json`, `exposed-kotlin-datetime`), HikariCP `7.1.0`, PostgreSQL JDBC `42.7.15`, and Flyway `13.15.0` (`flyway-core` + `flyway-database-postgresql`).
- **Transaction execution:** `PostgresDatabaseClient` executes synchronous Exposed `transaction(database)` blocks inside `withContext(ioDispatcher)`. Keeping the transaction lambda non-suspending prevents callers from holding DB transactions and PgBouncer connections open across network I/O while keeping callers suspending and non-blocking on Netty's event loop.
- **TIMESTAMPTZ mapping:** A `core/db/` `Table.timestamptz(name)` column helper bridges PostgreSQL `TIMESTAMPTZ` to `kotlin.time.Instant` so feature tables and domain models never import `java.time`.

### 4. Separate `db/seed/` SQL loader outside Flyway schema history
- **Decision:** Keep versioned schema migrations strictly in `backend/src/main/resources/db/migration/` (`V1__create_accounts_and_devices.sql`) and dev fixture data in `backend/src/main/resources/db/seed/dev_seed.sql` loaded by `DevSeedLoader`.
- **Rationale:** Keeps `flyway_schema_history` clean across all environments (so `flyway.validate()` never fails due to environment-specific repeatable migrations), while enforcing a hard runtime guard (`DatabaseEnvironment.DEVELOPMENT` only; throws `IllegalStateException` otherwise). `DatabaseMigrator` configures `cleanDisabled = true` and `validateOnMigrate = true` so Flyway cannot accidentally wipe a database.

### 5. Testcontainers 2.x real-PostgreSQL harness
- **Decision:** Use `org.testcontainers:testcontainers-bom:2.0.5` with `testcontainers-postgresql` and `testcontainers-junit-jupiter` targeting `postgres:17-alpine`. Integration tests are annotated `@Tag("integration")` for easy selective local filtering while remaining enabled by default in `:backend:test` so CI always runs them against real PostgreSQL with zero silent skipping.

## Risks / Trade-offs

- **[Risk] Windows developer workstation without Docker cannot run Testcontainers locally** → Integration tests never silently skip (`disabledWithoutDocker` is NOT used); pure unit tests verify config, environment gating, health check behavior, and validation without Docker, while CI (Ubuntu with Docker) and Docker-enabled workstations run the full Testcontainers suite.
- **[Risk] Future synced tables added in #31+ could accidentally omit RLS or `tempo_app` grants** → Document mandatory RLS + grant checklist in `docs/agents/BACKEND.md` and keep `PostgresTestHarness` reusable so every new table's migration gets an RLS isolation test.
- **[Risk] Concurrent Wave 1 edits to `gradle/libs.versions.toml`, `backend/build.gradle.kts`, and `docs/agents/BACKEND.md`** → Keep additions clean, alphabetically/sectionally grouped, and avoid touching `core/config/`, `core/http/`, `.github/workflows/ci.yml`, or `release-please-config.json`.
