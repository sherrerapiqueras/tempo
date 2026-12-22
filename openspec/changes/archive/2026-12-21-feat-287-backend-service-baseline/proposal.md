# Proposal

## Why

Issue #287 (part of Epic #273) establishes the operational baseline for the `:backend` Ktor service scaffolded in #284 so future persistence (#286), auth (#290), and sync (#294) features build on consistent fail-fast configuration, privacy-safe structured observability, readiness probing, and a single machine-readable HTTP error contract.

## What Changes

- Add typed environment configuration (`core/config/`) with `AppConfig.fromEnv(env)` and `AppEnvironment` (`LOCAL`, `TESTING`, `PRODUCTION`; fail-safe `PRODUCTION` default when `TEMPO_ENV` is unset/blank) that validates every key up front, reports all missing or invalid keys in one startup failure, applies local defaults only in `local`, requires explicit `DATABASE_URL` in `testing`/`production`, and redacts secrets in `toString()` and `toSafeSummary()`.
- Add structured logging and request correlation (`core/observability/` + `logback.xml`) using `ktor-server-call-id` and `logstash-logback-encoder`, propagating sanitized `X-Request-Id` headers and SLF4J MDC `correlationId`, supporting `LOG_FORMAT=JSON` (Cloud Logging-friendly) and `LOG_FORMAT=PRETTY`, and logging only path (never query strings, bodies, credentials, or user content).
- Add an unauthenticated readiness probe (`GET /health/ready`) backed by an injected `ReadinessCheck` functional interface with `READINESS_TIMEOUT_MS` timeout enforcement, returning `200 OK` `{"status":"ready"}` when ready or `503 Service Unavailable` with RFC 9457 `application/problem+json` (`SERVICE_UNAVAILABLE`, `retryable = true`) when unhealthy or timed out.
- Add an RFC 9457 `application/problem+json` HTTP error contract (`core/http/`) using `ktor-server-status-pages`, including `ProblemDetails`, `FieldError`, the initial stable `ErrorCode` catalog (referenced by the upcoming OpenAPI spec in #31), `ApiException` hierarchy, and `StatusPages` handlers for `ApiException`, malformed requests (`400`), `404`/`405` status responses, and unhandled `Throwable` (`500` `INTERNAL_ERROR` without stack-trace leakage).
- Update `docs/agents/BACKEND.md` with the #287 configuration keys, logging/privacy rules, health probe routes, and RFC 9457 error code catalog, and add comprehensive unit and HTTP route tests.
- Explicit non-goals: No PostgreSQL/Exposed/HikariCP/Flyway wiring (#286), no CI workflow or release-please changes (#285), no Docker Compose changes (#286), and no Android/`:app` changes.

## Capabilities

### New Capabilities
- `backend-configuration`: Typed environment parsing, fail-fast multi-error startup validation, environment-gated defaults, and secret redaction for `:backend`.
- `backend-observability`: Request correlation IDs (`X-Request-Id` validation/generation/propagation), structured JSON and pretty logging, privacy-preserving call logging, and timeout-bounded readiness probing.
- `backend-error-contract`: RFC 9457 `application/problem+json` response schema, stable `ErrorCode` catalog, `ApiException` hierarchy, and global HTTP exception/status mapping.

### Modified Capabilities
- `backend-service-runtime`: Update startup wiring to load `AppConfig` from environment variables (replacing standalone port-only parsing), wire `ReadinessCheck` into `AppDependencies`, and document the #287 baseline contracts in `docs/agents/BACKEND.md`.

## Impact

- **Dependencies (`gradle/libs.versions.toml`, `backend/build.gradle.kts`):** Add `ktor-server-call-id`, `ktor-server-status-pages` (Ktor `3.6.3`), and `logstash-logback-encoder` (`9.0`).
- **Backend source (`backend/src/main/`):** New packages `core/config/`, `core/observability/`, expanded `core/http/`, `features/health/`, `AppDependencies.kt`, `Application.kt`, and `resources/logback.xml`.
- **Backend tests (`backend/src/test/`):** Unit and `ktor-server-test-host` suites for config validation/redaction, correlation IDs and logging safety, health probes, and RFC 9457 error handling.
- **Docs:** `docs/agents/BACKEND.md`.
