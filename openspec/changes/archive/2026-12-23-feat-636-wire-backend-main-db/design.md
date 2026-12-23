# Design: Live Backend Runtime Wiring (`#636`)

## Approach

Follow the existing `MigrationCli` / `MigrateMain.kt` separation in `:backend`: keep `Main.kt` as a thin Netty entrypoint (excluded from Kover) and place the testable runtime wiring in `LiveBackendRuntime.kt` under `com.mandrecode.tempo.backend` (measured by Kover).

### Components

1. **`LiveBackendRuntime` (`backend/src/main/kotlin/com/mandrecode/tempo/backend/LiveBackendRuntime.kt`)**
   - Holds `config: AppConfig`, `databaseConfig: DatabaseConfig`, `dependencies: AppDependencies`, and `databaseResources: DatabaseResources`.
   - Implements `AutoCloseable` with an `AtomicBoolean(false)` guard so `close()` invokes `databaseResources.close()` at most once across concurrent or repeated shutdown triggers.
   - Companion factory `create(env, initializeDatabase, buildDependencies)`:
     1. Parses `AppConfig.fromEnv(env)` and `DatabaseConfig.fromEnv(env)` fail-fast before opening any pool.
     2. Sets `LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT` to `config.logFormat.name`.
     3. Logs `config.toSafeSummary()` and `databaseConfig.toString()` (both redact secrets).
     4. Calls `DatabaseBootstrap.initialize(databaseConfig)`.
     5. Calls `AppDependencies.withDatabase(config = config, databaseClient = resources.client, databaseHealthCheck = resources.healthCheck)` inside a `runCatching` block that closes `resources` on failure (attaching any close error via `addSuppressed` so the root exception is preserved).
   - Runner function `run(env, initializeDatabase, buildDependencies, shutdownHookRegistrar, startServer)`:
     1. Creates the `LiveBackendRuntime`.
     2. Creates a JVM shutdown hook `Thread({ runtime.close() }, "tempo-backend-shutdown")` and registers it via `shutdownHookRegistrar`.
     3. Invokes `startServer(runtime)` inside `try { ... } finally { shutdownHookRegistrar.unregister(hook); runtime.close() }`.
     4. The default JVM `ShutdownHookRegistrar` swallows `IllegalStateException` on `removeShutdownHook` (which the JVM throws if shutdown is already in progress).
2. **`Main.kt`**
   - Calls `LiveBackendRuntime.run(env = System.getenv())` with a `startServer` lambda that creates `embeddedServer(factory = Netty, port = runtime.config.port, host = DEFAULT_HOST) { monitor.subscribe(ApplicationStopped) { runtime.close() }; module(runtime.dependencies) }.start(wait = true)`.

### Data Invariants & Idempotency Rules

- **Fail-fast config before I/O:** Both `AppConfig.fromEnv` and `DatabaseConfig.fromEnv` complete before `DatabaseBootstrap.initialize` opens any connection pool.
- **No secret leakage:** Only `AppConfig.toSafeSummary()` and `DatabaseConfig.toString()` are logged.
- **Single-close invariant:** `AtomicBoolean.compareAndSet(false, true)` guarantees `databaseResources.close()` runs at most once even if `ApplicationStopped`, the JVM shutdown hook, and `finally` all fire or race.
- **Primary error preservation:** If `buildDependencies` fails and `resources.close()` also throws, the close exception is attached with `addSuppressed` and the original exception propagates.
- **Shutdown hook hygiene:** The hook is unregistered in `finally` after `startServer` exits normally or with an exception, avoiding leaked references in the JVM shutdown hook table. `IllegalStateException` during JVM shutdown is ignored safely.
- **Migration/seed gating unchanged:** `DatabaseBootstrap.initialize` continues to auto-migrate and seed strictly when `TEMPO_ENV=local`.

### Route Note

The anonymous account creation endpoint in `AccountRoutes.kt` is `POST /v1/accounts` (returning `201 Created` with `AuthTokensResponse`). The integration test exercises `GET /health/ready` (`200 OK`) and `POST /v1/accounts` (`201 Created`) via `LiveBackendRuntime.create(...)` + `Application.module(runtime.dependencies)`.

### Verification Plan

- Unit tests (`LiveBackendRuntimeTest`):
  - Live `AppDependencies` has non-null `accountAuthService`, `accountLinkingService`, `accountLifecycleService`.
  - Readiness check delegates to `databaseHealthCheck.isReady()`.
  - Redacted startup logging never emits `DATABASE_URL`, passwords, `AUTH_JWT_SECRET`, or `AUTH_TOKEN_PEPPER`.
  - `close()` is idempotent under repeated and concurrent calls.
  - Failure in `buildDependencies` closes `databaseResources` once and rethrows the original error (and attaches suppressed close failure if any).
  - Failure in `startServer` closes `databaseResources` once, unregisters the shutdown hook, and rethrows.
  - Shutdown hook triggers `runtime.close()` idempotently; `IllegalStateException` during `unregister` is swallowed safely.
  - Invalid `AppConfig` or `DatabaseConfig` fails before initializing the database.
- Integration test (`LiveBackendRuntimeIntegrationTest`, `@Tag("integration")`):
  - Uses `PostgresTestHarness` (Testcontainers `postgres:17-alpine`) with `TEMPO_ENV=local` and `DatabaseBootstrap` + `AppDependencies.withDatabase` via `LiveBackendRuntime.create(...)`.
  - Verifies `GET /health/ready` returns `200 OK` and `POST /v1/accounts` returns `201 Created` with non-empty tokens, and verifies `runtime.close()` closes the pool cleanly.
- Quality gates:
  - `./gradlew :backend:ktlintFormat :backend:ktlintCheck :backend:detekt :backend:build :backend:koverVerify` (note: Docker daemon availability determines whether Testcontainers `@Tag("integration")` tests run locally).
