# BACKEND.md

Reference rules and architectural boundaries for the `:backend` runtime module (`backend/`).
Permitted by #277; scaffolded in #284.

## Module Boundaries

- **Plain JVM module:** `:backend` targets the **highest LTS JDK** via Gradle toolchain — currently
  **JDK 25 LTS** (independent of `:app`'s JDK 21 Android toolchain). It has **zero Android
  dependencies** — no Android SDK, AndroidX, Compose, Room, or Hilt.
- **Strict isolation from `:app`:** `:backend` must not depend on `:app`, and `:app` must not depend
  on `:backend`. The **OpenAPI contract** is the only coupling between them.
- **No shared multiplatform (KMP) module in 2.0:** This is a deliberate decision, not an oversight.
  API DTOs are duplicated on both sides and kept honest by the OpenAPI specification and contract
  tests. Extracting a shared KMP module (for example, to share domain/sync logic across native
  per-platform clients) is deferred to milestone **3.0**.
- **Base package:** `com.mandrecode.tempo.backend`.

## Architecture & Package Layout

`:backend` is a **modular monolith** — one deployable Ktor service backed by one PostgreSQL
database, organized into cross-cutting `core/` packages and cohesive `features/` slices (mirroring
`:app`'s layout):

```text
backend/
├── build.gradle.kts
├── detekt.yml                          # Pure Kotlin/Ktor detekt config (no Android/Compose overrides)
└── src/
    ├── main/
    │   ├── kotlin/com/mandrecode/tempo/backend/
    │   │   ├── Main.kt                 # Thin Netty embeddedServer entrypoint (excluded from Kover)
    │   │   ├── Application.kt          # Port parsing (resolvePort) + Application.module(deps)
    │   │   ├── AppDependencies.kt      # Plain manual composition root (no runtime DI framework)
    │   │   ├── core/                   # Cross-cutting infrastructure (config/, db/, http/, observability/)
    │   │   │   ├── db/
    │   │   │   │   ├── DatabaseBootstrap.kt      # Startup orchestration (local-only migrate/seed + runtime pool)
    │   │   │   │   ├── DatabaseClient.kt         # Typed inAccountTransaction / inSystemTransaction runner
    │   │   │   │   ├── DatabaseConfig.kt         # Env-backed DB config with secret redaction
    │   │   │   │   ├── DatabaseEnvironment.kt    # TEMPO_ENV gating (fail-safe PRODUCTION default)
    │   │   │   │   ├── DatabaseHealthCheck.kt    # SELECT 1 readiness check ready for /health/ready
    │   │   │   │   ├── DatabaseMigrator.kt       # Flyway migration runner (local-only on startup)
    │   │   │   │   ├── DevSeedLoader.kt          # Local-only idempotent seed loader (throws outside local)
    │   │   │   │   ├── ExposedColumnTypes.kt     # TIMESTAMPTZ <-> kotlin.time.Instant bridge
    │   │   │   │   └── HikariDataSourceFactory.kt# PgBouncer-safe HikariCP pool configuration
    │   │   │   └── http/
    │   │   │       └── Plugins.kt      # ContentNegotiation, CallLogging, Routing installation
    │   │   └── features/               # Cohesive feature slices (health/, accounts/, sync/, sharing/)
    │   │       ├── accounts/
    │   │       │   ├── data/
    │   │       │   │   ├── repository/ # PostgresAccountRepository, PostgresDeviceRepository
    │   │       │   │   └── table/      # AccountsTable, DevicesTable (Exposed SQL DSL)
    │   │       │   └── domain/
    │   │       │       ├── model/      # Account, Device (pure Kotlin, kotlin.time.Instant)
    │   │       │       └── repository/ # AccountRepository, DeviceRepository interfaces
    │   │       └── health/
    │   │           ├── dto/            # @Serializable HTTP DTOs (HealthResponse)
    │   │           └── routes/         # Ktor Route extensions (GET /health/live)
    │   └── resources/
    │       ├── db/
    │       │   ├── migration/          # Versioned Flyway SQL migrations (V1__*.sql)
    │       │   └── seed/               # Dev-only idempotent fixture SQL (dev_seed.sql)
    │       └── logback.xml             # SLF4J / Logback logging configuration
    └── test/
        └── kotlin/com/mandrecode/tempo/backend/
            ├── ApplicationPortTest.kt
            ├── core/db/                # Unit tests + Testcontainers Postgres 17 RLS/Flyway suites
            └── features/
                ├── accounts/           # Model validation + Testcontainers CRUD suite
                └── health/routes/
                    └── HealthRoutesTest.kt
```

### Internal Boundaries & Dependency Wiring

- **Cross-feature isolation:** Features under `features/<name>/` communicate with other features
  only through explicit service interfaces and **never** query another feature's database tables
  directly.
- **Plain manual constructor wiring:** Wire all services, repositories, and shared configuration
  explicitly in `AppDependencies` and pass it into `Application.module(dependencies)`. Do not add a
  runtime DI container (Koin/Hilt/Guice). Tests pass test/fake `AppDependencies` directly into
  `testApplication { application { module(testDeps) } }`.

## Core Stack Baseline

- **Language & runtime:** Latest stable Kotlin (matching `libs.versions.toml`, currently `2.5.0`) on
  **JDK 25 LTS** via `kotlin { jvmToolchain(25) }`
- **Server framework:** Latest stable **Ktor** (`3.6.3`) with **Netty** (`ktor-server-netty`),
  `ContentNegotiation` (`kotlinx.serialization`), `Routing`, and `CallLogging` (`logback-classic`)
- **Packaging:** Standard Gradle `application` plugin (`mainClass = "com.mandrecode.tempo.backend.MainKt"`),
  supporting `./gradlew :backend:run` locally and `./gradlew :backend:installDist` for container builds
- **Datastore:** PostgreSQL 17 with migration-managed schema — Exposed v1 SQL DSL (`exposed-core`,
  `exposed-jdbc`, `exposed-json`, `exposed-kotlin-datetime`), HikariCP, PostgreSQL JDBC driver,
  Flyway (`flyway-core` + `flyway-database-postgresql`), and structural Row-Level Security (#286)
- **Date/Time:** `kotlin.time` and `kotlinx-datetime` (no `java.util.Date` or `java.time` in
  application logic, matching `:app` conventions)
- **Serialization:** `kotlinx.serialization`
- **Dependencies:** All versions live in `gradle/libs.versions.toml` — the version catalog stays the
  single source of truth across `:app` and `:backend`. Do not introduce libraries without approval.

## Commands

```bash
./gradlew :backend:build            # Compile, test, and package :backend
./gradlew :backend:test             # Run backend JUnit Jupiter tests
./gradlew :backend:run              # Start the Ktor Netty server locally (default port 8080; override via PORT)
./gradlew :backend:ktlintFormat     # Auto-fix formatting for backend sources
./gradlew :backend:ktlintCheck      # Verify formatting (plain-JVM `ktlint_official` rules, android = false)
./gradlew :backend:detekt           # Static analysis against backend/detekt.yml (zero baseline)
./gradlew :backend:koverVerify      # Enforce coverage thresholds (80% line, 70% branch)
./gradlew :backend:koverHtmlReport  # Generate HTML coverage report in backend/build/reports/kover/
./gradlew :backend:koverXmlReport   # Generate XML coverage report in backend/build/reports/kover/
bash scripts/ci/test-classify-changed-paths.sh  # Verify CI path-filtering classifier rules
```

## Shared Conventions & Android Exemptions

### Shared Kotlin rules (apply to `:backend`)

- Trailing commas in multi-line declarations
- `ktlint` formatting (`./gradlew ktlintFormat` before every commit; `:backend` runs with
  `android = false` and `ktlint_code_style = ktlint_official` under `[backend/**.{kt,kts}]` in
  `.editorconfig` so plain-JVM Kotlin rules apply)
- `detekt` static analysis against dedicated `backend/detekt.yml` (pure Kotlin/Ktor rules with
  standard `LongParameterList: 6` and no Android/Compose overrides) — **zero baseline**. Unlike
  `:app` (which carries a frozen legacy baseline), `:backend` is greenfield code and must never
  introduce a detekt baseline file or grow suppressions
- `kotlinx-datetime` and `kotlinx.serialization`
- Conventional Commits, branch naming, PR review loop, and OpenSpec workflow per [`AGENTS.md`](../../AGENTS.md)

### Android-only rules (do NOT apply to `:backend`)

`:backend` is exempt from Android-specific rules in `AGENTS.md` and the `:app` layer docs:
- Jetpack Compose, Material 3, `@Preview` source-set placement, screenshot tests
- Room entities, DAOs, KSP schema exports, SQLCipher
- `stringResource()` / Android localization parity (`values-*/strings.xml`)
- `kotlinx.collections.immutable` UI state wrappers
- Hilt DI and Android lifecycle / WorkManager / AlarmManager rules

## Privacy, Security & Operational Guardrails

- **Local-first, opt-in by default:** The backend serves opt-in cloud capabilities only. Never expand
  what leaves the device without updating [`docs/design/sync-boundary.md`](../design/sync-boundary.md)
  in the same PR.
- **No sensitive data in logs:** Never log user content (task titles, descriptions, category names),
  tokens, or credentials. Use structured logs with request correlation IDs.
- **Configuration & secrets:** Read configuration from environment variables, validate at startup,
  and fail fast on missing or invalid values. Never commit secrets to version control.
- **Consistent error contract:** Endpoints share a single machine-readable error format (RFC 9457
  `application/problem+json` planned in #287) so clients branch on stable error codes, never on human
  message strings. Unhandled exceptions return the error contract shape — never stack traces.
- **Health probes:** Liveness (`GET /health/live`) and readiness (`GET /health/ready`, reflecting
  database reachability in #287) are unauthenticated.

## PostgreSQL Persistence, Multi-Tenancy & Migrations (#286)

### Schema Conventions

- **Primary keys:** `UUID` on every entity table (never sequential integer IDs).
- **Timestamps:** `TIMESTAMPTZ NOT NULL DEFAULT NOW()` in SQL; mapped to `kotlin.time.Instant` via
  `Table.timestamptz(name)` in `core/db/ExposedColumnTypes.kt` so `features/` code never imports
  `java.time`.
- **Tenant ownership:** Every tenant-owned child table carries an explicit
  `account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE CASCADE` column and index.
- **Foundational vs synced tables:** `V1__create_accounts_and_devices.sql` establishes `accounts`,
  `devices`, `app_current_account_id()`, and the RLS enforcement harness. Synced entity tables
  (`categories`, `tasks`, `task_sections`, `tombstones`) will be added in a follow-up migration once
  #31 finalizes the OpenAPI sync contract.

### Defense-in-Depth Multi-Tenancy (PostgreSQL RLS)

Cross-account isolation is enforced structurally inside PostgreSQL so an omitted `WHERE` clause
cannot leak or mutate another tenant's rows:

1. **Separate database roles:**
   - `tempo_migrator` — privileged schema owner used exclusively by Flyway migrations (over a direct,
     unpooled connection in testing/production).
   - `tempo_app` — restricted runtime role (`LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT
     NOREPLICATION NOBYPASSRLS`) with explicit table-level `SELECT, INSERT, UPDATE, DELETE` grants
     only. Never owns tables, cannot run DDL, and has zero access to `flyway_schema_history`.
2. **Mandatory RLS on every tenant-owned table:**
   - Every new migration creating a tenant-owned table **must** execute both
     `ALTER TABLE <t> ENABLE ROW LEVEL SECURITY;` and `ALTER TABLE <t> FORCE ROW LEVEL SECURITY;`,
     attach a policy checking `app_current_account_id()`, grant `SELECT, INSERT, UPDATE, DELETE` on
     `<t>` to `tempo_app`, and add a real-PostgreSQL RLS isolation test using `PostgresTestHarness`.
3. **Transaction-local tenant binding (PgBouncer-safe):**
   - `DatabaseClient.inAccountTransaction(accountId)` runs inside `withContext(Dispatchers.IO)` and
     executes `SELECT set_config('app.current_account_id', ?, true)` (`is_local = true`). Because
     the setting is strictly transaction-scoped, it automatically resets at transaction end and is
     100% compatible with Neon PgBouncer transaction pooling (`prepareThreshold = 0`).
   - `DatabaseClient.inSystemTransaction` explicitly clears `app.current_account_id` (`''`) and is
     reserved solely for unauthenticated infrastructure flows (`SELECT 1` readiness checks via
     `DatabaseHealthCheck.isReady()` and minting new accounts in `PostgresAccountRepository.create`).
   - Queries under `tempo_app` without an active account context always return zero tenant rows.

### Flyway Migration & Dev-Seeding Workflow

- **Versioned migrations:** Add forward-only SQL migrations under
  `backend/src/main/resources/db/migration/` using Flyway naming (`V<N>__<description>.sql`).
  `DatabaseMigrator` enforces `validateOnMigrate = true`, `baselineOnMigrate = false`, and
  `cleanDisabled = true`.
- **Environment gating (`TEMPO_ENV`):**
  - Startup auto-migration (`DatabaseMigrator.migrateOnStartupIfLocal`) and idempotent local
    fixture seeding (`DevSeedLoader`, reading `backend/src/main/resources/db/seed/dev_seed.sql`)
    run **only** when `TEMPO_ENV=local`.
  - In `testing`, `production`, or when `TEMPO_ENV` is unset (fail-safe `PRODUCTION`), startup
    auto-migration is skipped (pre-deploy migrations run in #288) and `DevSeedLoader` refuses to
    run (`IllegalStateException`).
- **Database environment variables (`DatabaseConfig.fromEnv`):**
  - `TEMPO_ENV` (`local` | `testing` | `production`; unset defaults safely to `production`)
  - `DATABASE_URL` (required in testing/production; defaults to `jdbc:postgresql://localhost:5432/tempo` in `local`)
  - `DATABASE_APP_USER` / `DATABASE_APP_PASSWORD` (defaults to `tempo_app` / `tempo_app_dev` in `local`)
  - `DATABASE_MIGRATOR_URL` / `DATABASE_MIGRATOR_USER` / `DATABASE_MIGRATOR_PASSWORD` (direct connection for Flyway; defaults to `tempo_migrator` / `tempo_migrator_dev` in `local`)
  - `DATABASE_MAX_POOL_SIZE` (optional positive integer, default `10`)
  - `DATABASE_SEED_LOCAL_DATA` (`true` | `false`; defaults to `true` in `local`, rejected if `true` outside `local`)

### Local PostgreSQL Development Stack & Real-Postgres Tests

Boot a local PostgreSQL 17 instance with both `tempo_migrator` and restricted `tempo_app`
(`NOBYPASSRLS`) roles provisioned via `docker/postgres/init/01-init-roles.sql`:

```bash
docker compose up -d          # Start postgres:17-alpine on localhost:5432
docker compose ps             # Verify postgres reports (healthy)
docker compose down -v        # Stop and wipe local dev volume when resetting from scratch
```

Persistence, migration, and RLS isolation tests run against real `postgres:17-alpine` via
Testcontainers 2.x (`@Tag("integration")`, never H2 or an in-memory substitute). Integration tests
require a running Docker daemon and execute as part of `./gradlew :backend:test` /
`./gradlew :backend:build` in Docker-enabled environments and CI.

## Testing & Quality Gates

- **Test stack:** JUnit Jupiter (`useJUnitPlatform()` with `junit-bom`, `junit-jupiter`, and
  `testRuntimeOnly(libs.junit.platform.launcher)` for Gradle 9), Google Truth assertions, MockK,
  `kotlinx-coroutines-test`, Ktor's `ktor-server-test-host` (`testApplication`), and Testcontainers
  2.x (`testcontainers-postgresql` + `testcontainers-junit-jupiter`).
- Unit tests cover routes, config/gating logic, validation, and conflict/sync rules.
- Persistence, Flyway migrations, and RLS policies must be tested against real PostgreSQL 17 via
  `PostgresTestHarness`, never mocked away or substituted with H2.
- API endpoints must be verified against the OpenAPI contract so client and server DTOs cannot drift.
- **Coverage thresholds (Kover):** `:backend` enforces **80% line** and **70% branch** coverage via
  `./gradlew :backend:koverVerify` (matching `:app`). Only the thin Netty entrypoint
  `com.mandrecode.tempo.backend.MainKt` is excluded so `resolvePort` and `Application.module` stay
  measured.
- **Blocking CI pipeline & path filtering (#285):** `.github/workflows/ci.yml` uses a single
  workflow where `check-context` delegates changed-path classification to
  `scripts/ci/classify-changed-paths.sh` (tested by `scripts/ci/test-classify-changed-paths.sh`):
  - Backend-only changes (`backend/**`, `docker-compose*.yml`, `api/**`) run only `⚙️ Backend CI`
    (`backend-check` on JDK 25: zero-baseline detekt guard rejecting `backend/detekt-baseline.xml`,
    `:backend:ktlintCheck`, `:backend:detekt`, `:backend:build`, Kover HTML/XML reports, and
    `:backend:koverVerify`) and skip Android jobs.
  - Android-only changes (`app/**`, `benchmark/**`, `detekt.yml`, `version.txt`, `distribution/**`, Android
    scripts under `scripts/`) run only Android jobs (scoping Android ktlint to
    `:app:ktlintCheck :benchmark:ktlintCheck`) and skip `⚙️ Backend CI`.
  - Shared build/config/workflow/classifier files, any unclassified root file, `workflow_dispatch`,
    and unresolvable git diff bases conservatively run **both** halves.
  - Docs/OpenSpec/metadata-only changes skip heavy build jobs while still completing `✅ CI Status`.
  - `✅ CI Status` is the authoritative cross-stack merge gate enforcing every selected half.

## Versioning & Release Decoupling

Tempo uses a **three-track versioning model** so backend deployments never couple to Play Store
releases:

1. **Android app (`:app`)** — Automated SemVer managed by `release-please` (`version.txt`,
   `CHANGELOG.md`). `release-please-config.json` sets `"exclude-paths"` (`backend`,
   `docker-compose.yml`, `docs`, `openspec`, `api`) so backend commits never bump `version.txt` or
   appear in `CHANGELOG.md`.
2. **Backend service (`:backend`)** — Unversioned continuously deployed service identified by git
   commit SHA and OCI container digest.
3. **OpenAPI contract (`#31`)** — Manually maintained `info.version` in spec PRs alongside the
   `/v1` URL prefix.

**Shared catalog convention:** Because `gradle/libs.versions.toml` is shared with `:app` and not in
`release-please`'s `exclude-paths`, put backend dependency updates in `chore(#ID):` commits (hidden
from `CHANGELOG.md`) or separate them from `feat:`/`fix:` commits when needed.

## To Be Filled In During Phase 2 (#287)

Update this document when the remaining Phase 2 issue lands:
- Typed environment configuration keys, structured JSON logging, `/health/ready` probe, and RFC 9457
  error code catalog (#287)
