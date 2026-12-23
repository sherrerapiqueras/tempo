# Proposal: Wire Backend `Main.kt` to `DatabaseBootstrap` and Live Account Services

**Originating issue:** [#636](https://github.com/sherrerapiqueras/tempo/issues/636)

## Why

The `:backend` module already implements PostgreSQL bootstrap (`DatabaseBootstrap.initialize`), readiness probing (`DatabaseHealthCheck`), and live account/auth composition (`AppDependencies.withDatabase`, wiring `AccountAuthService`, `AccountLinkingService`, and `AccountLifecycleService` from #290–#293). However, `backend/src/main/kotlin/com/mandrecode/tempo/backend/Main.kt` still calls `AppDependencies.default(config = config)`, leaving PostgreSQL uninitialized and causing live account endpoints to return `503 Service Unavailable` when run via `:backend:run` or deployed to Cloud Run.

## What Changes

- Extract a testable live startup wiring helper (`LiveBackendRuntime.kt` in `com.mandrecode.tempo.backend`) used by `Main.kt`:
  - Parse both `AppConfig.fromEnv(env)` and `DatabaseConfig.fromEnv(env)`.
  - Configure `LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT` before emitting startup logs.
  - Log only redacted summaries (`config.toSafeSummary()` and `databaseConfig.toString()`), never secrets or raw environment maps.
  - Initialize PostgreSQL resources via `DatabaseBootstrap.initialize(databaseConfig)`.
  - Build `AppDependencies.withDatabase(config = config, databaseClient = resources.client, databaseHealthCheck = resources.healthCheck)` so `accountAuthService`, `accountLinkingService`, `accountLifecycleService`, and `readinessCheck` are live.
  - Close `DatabaseResources` safely if `AppDependencies.withDatabase(...)` fails after DB initialization.
  - Provide idempotent, thread-safe `close()` guarded by `AtomicBoolean`.
  - Provide a lifecycle runner wiring JVM shutdown hook registration/deregistration and startup-failure cleanup around `embeddedServer(...).start(wait = true)`.
- Update `Main.kt` to remain a thin Netty entrypoint delegating to `LiveBackendRuntime`, subscribing `runtime.close()` on Ktor's `ApplicationStopped` monitor event as well as JVM shutdown and startup failure paths.
- Add unit tests (`LiveBackendRuntimeTest`) verifying live service wiring, readiness delegation to `DatabaseHealthCheck`, redacted startup logging, resource cleanup when dependency construction or server startup fails, shutdown hook lifecycle, and idempotent `close()`.
- Add a Testcontainers PostgreSQL 17 integration test (`LiveBackendRuntimeIntegrationTest`, `@Tag("integration")`) verifying `GET /health/ready` returns `200 OK` and `POST /v1/accounts` returns `201 Created` through `DatabaseBootstrap` + `AppDependencies.withDatabase`.

## Non-Goals

- Changing Android `:app` code, `docs/ROADMAP.md`, or `openspec/changes/feat-291-block-store-cloud-secrets/`.
- Changing existing HTTP route contracts (the anonymous account creation route remains `POST /v1/accounts`).
- Introducing a DI framework or a `backend/detekt-baseline.xml` file.
- Changing migration/seed gating rules (`TEMPO_ENV=local` only for startup migration and seeding).
- Adding new dependencies to `gradle/libs.versions.toml`.

## Affected Capabilities

- `backend-service-runtime` (modified: live database bootstrap, live account service composition, and idempotent shutdown lifecycle on server startup).
