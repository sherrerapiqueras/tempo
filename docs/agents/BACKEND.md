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
  API DTOs are hand-written on both sides and kept honest by the OpenAPI specification and
  automated contract tests (`:contract-test-support`, `#297`; see
  [`docs/design/api-contract-strategy.md`](../design/api-contract-strategy.md)). Extracting a
  shared KMP module (for example, to share domain/sync logic across native per-platform clients) is
  deferred to milestone **3.0**.
- **Base package:** `com.mandrecode.tempo.backend`.

## Architecture & Package Layout

`:backend` is a **modular monolith** — one deployable Ktor service backed by one PostgreSQL
database, organized into cross-cutting `core/` packages and cohesive `features/` slices (mirroring
`:app`'s layout):

```text
backend/
├── Dockerfile                          # Multi-stage JDK 25 -> non-root JRE 25 layered OCI image (#288)
├── build.gradle.kts
├── detekt.yml                          # Pure Kotlin/Ktor detekt config (no Android/Compose overrides)
└── src/
    ├── main/
    │   ├── kotlin/com/mandrecode/tempo/backend/
    │   │   ├── Main.kt                 # Thin Netty embeddedServer entrypoint (excluded from Kover)
    │   │   ├── Application.kt          # Application.module(deps) Ktor module wiring
    │   │   ├── AppDependencies.kt      # Plain manual composition root (no runtime DI framework)
    │   │   ├── core/                   # Cross-cutting infrastructure (config/, db/, http/, observability/)
    │   │   │   ├── config/
    │   │   │   │   └── AppConfig.kt    # Typed env parsing, multi-error fail-fast validation, SecretValue
    │   │   │   ├── db/
    │   │   │   │   ├── DatabaseBootstrap.kt      # Startup orchestration (local-only migrate/seed + runtime pool)
    │   │   │   │   ├── DatabaseClient.kt         # Typed inAccountTransaction / inSystemTransaction runner
    │   │   │   │   ├── DatabaseConfig.kt         # Env-backed DB config with secret redaction
    │   │   │   │   ├── DatabaseEnvironment.kt    # TEMPO_ENV gating (fail-safe PRODUCTION default)
    │   │   │   │   ├── DatabaseHealthCheck.kt    # SELECT 1 readiness check ready for /health/ready
    │   │   │   │   ├── DatabaseMigrator.kt       # Flyway migration runner (local-only on startup)
    │   │   │   │   ├── DevSeedLoader.kt          # Local-only idempotent seed loader (throws outside local)
    │   │   │   │   ├── ExposedColumnTypes.kt     # TIMESTAMPTZ <-> kotlin.time.Instant bridge
    │   │   │   │   ├── HikariDataSourceFactory.kt# PgBouncer-safe HikariCP pool configuration
    │   │   │   │   └── MigrateMain.kt            # Pre-deploy Flyway CLI entrypoint + MigrationCli (#288)
    │   │   │   ├── http/
    │   │   │   │   ├── ApiException.kt # Typed HTTP exception hierarchy
    │   │   │   │   ├── ErrorCode.kt    # Stable UPPER_SNAKE_CASE error catalog
    │   │   │   │   ├── Plugins.kt      # CallId, CallLogging, ContentNegotiation, StatusPages, Routing
    │   │   │   │   ├── ProblemDetails.kt # RFC 9457 application/problem+json DTO + FieldError
    │   │   │   │   └── StatusPages.kt  # Global HTTP exception/status-to-ProblemDetails mapping
    │   │   │   └── observability/
    │   │   │       ├── BackendMetrics.kt            # Swappable metrics interface, DbPoolSnapshot, allowlist & label sanitizer
    │   │   │       ├── CorrelationId.kt             # X-Request-Id sanitization, UUID generation, MDC key
    │   │   │       ├── HikariPoolMetricsCollector.kt# Safe HikariPoolMXBean snapshot reader
    │   │   │       ├── LogFormatEncoder.kt          # Janino-free JSON (Cloud Logging) / PRETTY Logback encoder
    │   │   │       └── StructuredLogBackendMetrics.kt# Default structured JSON metric event emitter
    │   │   └── features/               # Cohesive feature slices (health/, accounts/, sync/, sharing/)
    │   │       ├── accounts/
    │   │       │   ├── data/
    │   │       │   │   ├── repository/ # PostgresAccountRepository, PostgresDeviceRepository
    │   │       │   │   └── table/      # AccountsTable, DevicesTable (Exposed SQL DSL)
    │   │       │   └── domain/
    │   │       │       ├── model/      # Account, Device (pure Kotlin, kotlin.time.Instant)
    │   │       │       └── repository/ # AccountRepository, DeviceRepository interfaces
    │   │       ├── health/
    │   │       │   ├── ReadinessCheck.kt # fun interface evaluated by GET /health/ready
    │   │       │   ├── dto/            # @Serializable HTTP DTOs (HealthResponse)
    │   │       │   └── routes/         # Ktor Route extensions (GET /health/live, GET /health/ready)
    │   │       └── sync/               # Delta sync pull/push slice (#296)
    │   │           ├── application/    # SyncService, SyncMutationProcessor, SyncRateLimiters
    │   │           ├── data/
    │   │           │   ├── repository/ # Membership, SyncQuery, SyncWrite, Idempotency, Purge helper
    │   │           │   └── table/      # SyncTables.kt (V5 Exposed definitions, xid8/jsonbText)
    │   │           ├── domain/
    │   │           │   ├── model/      # SyncModels.kt (pure Kotlin)
    │   │           │   ├── repository/ # CategoryMembershipRepository, Sync{Query,Write,Idempotency}Repository
    │   │           │   └── service/    # SyncCursorCodec, SyncPatchValidator, SyncMergeEngine
    │   │           ├── dto/            # SyncDtos.kt (OpenAPI 3.1 wire DTOs)
    │   │           └── routes/         # SyncRoutes.kt (GET /v1/sync/pull, POST /v1/sync/push)
    │   └── resources/
    │       ├── db/
    │       │   ├── migration/          # Versioned Flyway SQL migrations (V1__*.sql)
    │       │   └── seed/               # Dev-only idempotent fixture SQL (dev_seed.sql)
    │       └── logback.xml             # SLF4J / Logback logging configuration (LogFormatEncoder)
    └── test/
        └── kotlin/com/mandrecode/tempo/backend/
            ├── core/
            │   ├── config/AppConfigTest.kt
            │   ├── db/                 # Unit tests + Testcontainers Postgres 17 RLS/Flyway suites
            │   ├── http/StatusPagesTest.kt
            │   └── observability/
            │       ├── BackendMetricsTest.kt
            │       └── ObservabilityTest.kt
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
  `Auth` (`ktor-server-auth`), `ContentNegotiation` (`kotlinx.serialization`), `Routing`, `CallId`,
  `CallLogging` (`logback-classic` + `logstash-logback-encoder`), and `StatusPages`
- **Authentication / JOSE:** `com.nimbusds:nimbus-jose-jwt` (`10.11.1`) for HS256 JWT access tokens
  with `kid` rotation and HMAC-SHA256-hashed opaque refresh tokens (shared with #292)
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
TEMPO_ENV=local ./gradlew :backend:run # Start Ktor Netty locally (TEMPO_ENV=local required for local defaults; default port 8080, override via PORT)
./gradlew :backend:ktlintFormat     # Auto-fix formatting for backend sources
./gradlew :backend:ktlintCheck      # Verify formatting (plain-JVM `ktlint_official` rules, android = false)
./gradlew :backend:detekt           # Static analysis against backend/detekt.yml (zero baseline)
./gradlew :backend:koverVerify      # Enforce coverage thresholds (80% line, 70% branch)
./gradlew :backend:koverHtmlReport  # Generate HTML coverage report in backend/build/reports/kover/
./gradlew :backend:koverXmlReport   # Generate XML coverage report in backend/build/reports/kover/
npx --yes @redocly/cli@2.99.0 lint api/openapi.yaml --config=api/redocly.yaml  # Validate OpenAPI 3.1 contract (#31)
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
- Room entities, DAOs, KSP schema exports, OS-protected SQLite (with transitional SQLCipher reverse migration, `#638`/`#642`)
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
  `application/problem+json`, implemented in #287) so clients branch on stable error codes, never on
  human message strings. Unhandled exceptions return the error contract shape — never stack traces.
- **Health probes:** Liveness (`GET /health/live`) and readiness (`GET /health/ready`, bounded by
  `READINESS_TIMEOUT_MS` and backed by `ReadinessCheck`) are unauthenticated.

## Service Baseline Contracts (#287)

### Environment Configuration (`core/config/AppConfig.kt`)

All runtime configuration is parsed at startup via `AppConfig.fromEnv(env: Map<String, String>)`.
Every key is validated up front; if one or more keys are missing or invalid, startup fails fast
with a single `AppConfigException` listing **all** errors.

| Key | Type / Allowed Values | Default (`local`) | Default (`testing` / `production`) | Notes |
|:---|:---|:---|:---|:---|
| `TEMPO_ENV` | `local`, `testing`, `production` (case-insensitive) | `local` (explicit) | `production` (fail-safe when unset/blank) | Fails fast on any unknown value |
| `PORT` | Integer `1..65535` | `8080` | `8080` | Netty listen port |
| `DATABASE_URL` | Non-blank string (**secret**) | `jdbc:postgresql://localhost:5432/tempo` | **Required** (startup fails if missing/blank) | Wrapped in `SecretValue`; redacted in `toString()` and `toSafeSummary()` |
| `LOG_FORMAT` | `PRETTY`, `JSON` (case-insensitive) | `PRETTY` | `JSON` | Controls Logback console output format |
| `READINESS_TIMEOUT_MS` | Positive integer (`>= 1`) | `2000` | `2000` | Timeout budget for `GET /health/ready` |

- **Secret safety:** Sensitive keys (`DATABASE_URL`) are wrapped in `SecretValue`, whose `toString()`
  always returns `[REDACTED]`. `AppConfig.toString()` delegates to `toSafeSummary()`, and validation
  error messages never echo secret values.

### Structured Logging, Correlation IDs & Privacy (`core/observability/`)

- **Correlation IDs (`X-Request-Id` / MDC `correlationId`):**
  - Incoming `X-Request-Id` headers are accepted only if non-empty, `<= 128` characters, and
    matching `^[A-Za-z0-9._-]+$` (preventing header/log injection).
  - Missing or unsafe values are replaced with a newly generated UUID.
  - Every HTTP response echoes the effective correlation ID in `X-Request-Id`, and SLF4J MDC
    carries `correlationId` for all route and error logs.
- **Log formats (`LogFormatEncoder` in `logback.xml`):**
  - `LOG_FORMAT=JSON`: Cloud Logging-friendly JSON lines with `timestamp`, `severity`, `message`,
    `logger`, allowlisted MDC `correlationId`, allowlisted structured metric arguments
    (`MetricFields.ALLOWLISTED_KEYS`), and `stack_trace` (when an exception is logged). Arbitrary
    MDC keys and unlisted structured arguments are dropped.
  - `LOG_FORMAT=PRETTY`: human-readable console pattern with `[correlationId]` for local dev.
- **Metrics & alerting (`BackendMetrics` / #289):**
  - `BackendMetrics` is wired into `AppDependencies` (defaulting to `StructuredLogBackendMetrics`)
    and emits structured JSON metric events (`event_type = "metric"`) for sync counters
    (`tempo.sync.pushes_accepted`, `tempo.sync.conflicts_resolved`, `tempo.sync.batches_rejected`)
    and DB telemetry (`tempo.db.pool.snapshot` via `HikariPoolMetricsCollector`,
    `tempo.db.query.duration_ms`) with low-cardinality label sanitization and zero user content.
  - Cloud Monitoring log-based metrics, anti-flap alerting policies, 14-day Cloud Logging retention,
    Log Explorer filters, and first-check triage steps live in
    [`docs/operations/backend-observability-runbook.md`](../operations/backend-observability-runbook.md).
- **Privacy guardrails ([`docs/design/privacy-and-data-protection.md`](../design/privacy-and-data-protection.md)):**
  - `CallLogging` logs only HTTP method, `call.request.path()` (never query strings), status code,
    duration in ms, and `correlationId`.
  - Never log query parameters, request/response bodies, tokens, credentials, user content (task
    titles, descriptions, category names), or client IP addresses.

### Health Probes (`features/health/`)

| Route | Auth | Healthy Response | Unhealthy / Timed-Out Response |
|:---|:---|:---|:---|
| `GET /health/live` | None | `200 OK` `application/json` `{"status":"ok"}` | Never touches external dependencies |
| `GET /health/ready` | None | `200 OK` `application/json` `{"status":"ready"}` | `503 Service Unavailable` `application/problem+json` (`code = "SERVICE_UNAVAILABLE"`, `retryable = true`) |

- `GET /health/ready` evaluates the `ReadinessCheck` functional interface injected via
  `AppDependencies`, bounded by `READINESS_TIMEOUT_MS` (`withTimeoutOrNull`). Exceptions thrown by
  the check are logged server-side and mapped to a sanitized `503` without leaking internal errors.

### RFC 9457 Error Contract & `ErrorCode` Catalog (`core/http/`)

All error responses return `Content-Type: application/problem+json` with `ProblemDetails`:

- Standard RFC 9457 fields: `type`, `title`, `status`, `detail`, `instance` (path only, no query string)
- Tempo extension fields: `code` (`ErrorCode`), `retryable` (`Boolean`), `correlationId` (`String?`),
  and optional `errors` (`List<FieldError>?`, omitted when absent)

| `ErrorCode` | HTTP Status | `type` URI | Default `retryable` |
|:---|:---|:---|:---|
| `INVALID_REQUEST` | `400` (`405` on method not allowed) | `https://tempo.mandrecode.com/errors/invalid-request` | `false` |
| `VALIDATION_FAILED` | `422` | `https://tempo.mandrecode.com/errors/validation-failed` | `false` |
| `UNAUTHORIZED` | `401` | `https://tempo.mandrecode.com/errors/unauthorized` | `false` |
| `FORBIDDEN` | `403` | `https://tempo.mandrecode.com/errors/forbidden` | `false` |
| `NOT_FOUND` | `404` | `https://tempo.mandrecode.com/errors/not-found` | `false` |
| `CONFLICT` | `409` | `https://tempo.mandrecode.com/errors/conflict` | `false` |
| `SYNC_CURSOR_EXPIRED` | `410` | `https://tempo.mandrecode.com/errors/sync-cursor-expired` | `false` |
| `INBOX_NOT_SHAREABLE` | `422` | `https://tempo.mandrecode.com/errors/inbox-not-shareable` | `false` |
| `RATE_LIMITED` | `429` | `https://tempo.mandrecode.com/errors/rate-limited` | `true` |
| `INTERNAL_ERROR` | `500` | `https://tempo.mandrecode.com/errors/internal-error` | `true` |
| `SERVICE_UNAVAILABLE` | `503` | `https://tempo.mandrecode.com/errors/service-unavailable` | `true` |

- `StatusPages` maps `ApiException`, `BadRequestException`/`ContentTransformationException` (`400`),
  `404`/`405` responses, and any unhandled `Throwable` (`500` `INTERNAL_ERROR` with a generic safe
  `detail`, zero stack-trace leakage, and full server-side exception logging with `correlationId`).

## PostgreSQL Persistence, Multi-Tenancy & Migrations (#286)

### Schema Conventions

- **Primary keys:** `UUID` on every entity table (never sequential integer IDs).
- **Timestamps:** `TIMESTAMPTZ NOT NULL DEFAULT NOW()` in SQL; mapped to `kotlin.time.Instant` via
  `Table.timestamptz(name)` in `core/db/ExposedColumnTypes.kt` so `features/` code never imports
  `java.time`.
- **Tenant ownership:** Every tenant-owned child table carries an explicit
  `account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE CASCADE` column and index.
- **Foundational vs synced tables:** `V1__create_accounts_and_devices.sql` establishes `accounts`,
  `devices`, `app_current_account_id()`, and the RLS enforcement harness. `V5__create_sync_tables.sql`
  (#296) adds `category_memberships`, `sync_categories`, `sync_task_sections`, `sync_tasks`,
  `sync_tombstones`, `sync_scope_removals`, `sync_push_idempotency`, `sync_purge_watermark`, and
  `sync_change_seq`, all protected by membership- or account-scoped `ENABLE` + `FORCE ROW LEVEL SECURITY`.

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
- **Scale-to-zero HikariCP defaults (`DatabaseConfig` / `HikariDataSourceFactory`):**
  - The runtime pool defaults to `minimumIdle = 0`, `idleTimeout = 60s` (`60_000 ms`), `keepaliveTime = 0` (overriding HikariCP 7's 2-minute default so idle pools never send pings that reset Neon's 5-minute auto-suspend), and lazy `initializationFailTimeout = -1` (skipping `checkFailFast()` so `/health/live`-only cold starts do not wake Neon). `buildMigratorHikariConfig` also explicitly sets `keepaliveTime = 0`.

### Local PostgreSQL Development Stack & Real-Postgres Tests

Boot a local PostgreSQL 17 instance with both `tempo_migrator` and restricted `tempo_app`
(`NOBYPASSRLS`) roles provisioned via `docker/postgres/init/01-init-roles.sql`:

```bash
docker compose up -d          # Start postgres:17-alpine on localhost:5432
docker compose ps             # Verify postgres reports (healthy)
docker compose down -v        # Stop and wipe local dev volume when resetting from scratch
```

To point a debug Android emulator build at a local `:backend:run` instance on port `8080`:
- **Default (`http://10.0.2.2:8080`):** Android 17 (`targetSdk = 37`) enforces
  `ACCESS_LOCAL_NETWORK` for RFC 1918 addresses including `10.0.2.2`. Debug builds declare this
  permission strictly in `app/src/debug/AndroidManifest.xml` and request it once when opening
  **Settings › Accounts & sync › Tempo account** (release builds omit it completely).
- **Loopback alternative:** Run `adb reverse tcp:8080 tcp:8080` and build with
  `"-Ptempo.apiBaseUrl=http://localhost:8080"` (or `127.0.0.1`), which is exempt from the local
  network permission prompt.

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
  `./gradlew :backend:koverVerify` (matching `:app`). Only the thin process entrypoints
  `com.mandrecode.tempo.backend.MainKt` and `com.mandrecode.tempo.backend.core.db.MigrateMainKt` are
  excluded so `AppConfig`, `Application.module`, and `MigrationCli` stay measured.
- **Blocking CI pipeline & path filtering (#285, #288):** `.github/workflows/ci.yml` uses a single
  workflow where `check-context` delegates changed-path classification to
  `scripts/ci/classify-changed-paths.sh` (tested by `scripts/ci/test-classify-changed-paths.sh`):
  - Backend-only changes (`backend/**`, `.dockerignore`,
    `.github/workflows/deploy-backend.yml`, `docker-compose*.yml`) run only `⚙️ Backend CI`
    (`backend-check` on JDK 25: zero-baseline detekt guard rejecting `backend/detekt-baseline.xml`
    and `contract-test-support/detekt-baseline.xml`, `:backend:ktlintCheck`, `:backend:detekt`,
    `:contract-test-support:ktlintCheck`, `:contract-test-support:detekt`,
    `:contract-test-support:test`, `:backend:build`, Kover HTML/XML reports, and
    `:backend:koverVerify`) and skip Android jobs.
  - Android-only changes (`app/**`, `benchmark/**`, `detekt.yml`, `version.txt`, `distribution/**`, Android
    scripts under `scripts/`) run only Android jobs (scoping Android ktlint to
    `:app:ktlintCheck :benchmark:ktlintCheck` plus `:contract-test-support:ktlintCheck`, and running
    `:contract-test-support:detekt` and `:contract-test-support:test`) and skip `⚙️ Backend CI`.
  - Shared contract/validator/build/config/workflow/classifier files (`api/**`,
    `contract-test-support/**`, `gradle/**`, `build.gradle.kts`, `settings.gradle.kts`, etc.), any
    unclassified root file, `workflow_dispatch`, and unresolvable git diff bases conservatively run
    **both** halves.
  - Docs/OpenSpec/metadata-only and OpenTofu infra changes (`infra/**`, `.github/workflows/infra.yml`) skip heavy Gradle build jobs while still completing `✅ CI Status`; OpenTofu changes are validated independently by `.github/workflows/infra.yml`.
  - `✅ CI Status` is the authoritative cross-stack merge gate enforcing every selected half.

## Versioning & Release Decoupling

Tempo uses a **three-track versioning model** so backend deployments never couple to Play Store
releases:

1. **Android app (`:app`)** — Automated SemVer managed by `release-please` (`version.txt`,
   `CHANGELOG.md`). `release-please-config.json` scopes the release package to `packages["app"]`
   (with `"changelog-path": "/CHANGELOG.md"`, `"version-file": "/version.txt"`, and
   `"include-component-in-tag": false`, paired with `.release-please-manifest.json` `"app"`) so
   **only** commits touching `app/` can bump `version.txt` or appear in `CHANGELOG.md`. (Note:
   `release-please`'s `exclude-paths` under `packages["."]` only matches directory prefixes via
   `file.indexOf(path + "/") === 0` and cannot exclude individual files or root-level files such as
   `docker-compose.yml`, `.dockerignore`, `gradle/libs.versions.toml`, or
   `.github/workflows/deploy-backend.yml`.)
2. **Backend service (`:backend`)** — Unversioned continuously deployed service identified by git
   commit SHA and OCI container digest.
3. **OpenAPI contract (`#31`)** — Manually maintained `info.version` in spec PRs alongside the
   `/v1` URL prefix.

**Commit & isolation convention:** Because `release-please` tracks only `app/`, backend commits
touching `backend/`, `docker/`, `docker-compose.yml`, `.dockerignore`, `gradle/libs.versions.toml`,
`.github/workflows/deploy-backend.yml`, `scripts/ci/`, `docs/`, `openspec/`, or `api/` can never
trigger an Android app release. Backend infrastructure tasks should still prefer `chore(#ID):`
commits, and keep Android-facing (`app/`) changes separate from backend PRs.

## Container Image, Pre-Deploy Migrations & Deployment (#288)

- **Layered OCI image:** `backend/Dockerfile` (paired with root `.dockerignore`) builds `:backend`
  on `eclipse-temurin:25-jdk` and copies third-party runtime jars and `backend*.jar` into separate
  layers on a non-root `eclipse-temurin:25-jre` runtime (`tempo` user, port `8080`).
- **Pre-deploy Flyway CLI:** `core/db/MigrateMain.kt` (`MigrationCli.runMigrations`) runs Flyway
  migrations against the direct unpooled `DATABASE_MIGRATION_URL` (Neon `tempo_migrator`) strictly
  before deploying a new Cloud Run revision. Runtime containers receive only the restricted pooled
  `DATABASE_URL` (`tempo_app` `NOBYPASSRLS`) and never run startup migrations outside `local`.
- **Testing deploy workflow & IaC (`#288`, `#649`):** Structural GCP (`europe-west1`) and Neon (`aws-eu-central-1`) resources are managed with OpenTofu under `infra/` (reusable `infra/modules/env/`, PBKDF2-encrypted EU GCS state, validated by `.github/workflows/infra.yml`). `.github/workflows/deploy-backend.yml` validates the container image on every backend push to `main` and deploys to Cloud Run (`europe-west1`) via keyless WIF OIDC, mounting `DATABASE_URL_TESTING`, `AUTH_JWT_SECRET_TESTING`, and `AUTH_TOKEN_PEPPER_TESTING` from EU-pinned Secret Manager. See [`docs/operations/backend-deployment.md`](../operations/backend-deployment.md) and [`infra/README.md`](../../infra/README.md) for the complete bootstrap guide, migration ordering & expand/contract rules, production path, rollback procedure, and cold-start measurement protocol.
