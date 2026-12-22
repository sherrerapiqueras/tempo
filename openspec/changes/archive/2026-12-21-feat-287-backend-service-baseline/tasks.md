# Tasks

## 1. Dependencies

- [x] 1.1 Add `ktor-server-call-id`, `ktor-server-status-pages`, and `logstash-logback-encoder` (`9.0`) to `gradle/libs.versions.toml` and `backend/build.gradle.kts`, and verify `:backend:compileKotlin` resolves them cleanly.

## 2. Typed Configuration & Secret Protection

- [x] 2.1 Implement `core/config/` (`AppEnvironment`, `LogFormat`, `SecretValue`, `AppConfigException`, `AppConfig.fromEnv`, `toSafeSummary`, redacted `toString()`) and verify with unit tests covering defaults, `local` vs `testing`/`production` (with fail-safe `PRODUCTION` default when `TEMPO_ENV` is unset), multi-error collection, unknown `TEMPO_ENV`, invalid numeric/enum values, and secret redaction.

## 3. Structured Logging & Request Correlation

- [x] 3.1 Implement `core/observability/` (`CorrelationId`, `LogFormatEncoder`, Logback `logback.xml` supporting `JSON` and `PRETTY` modes) and install `CallId` + privacy-safe `CallLogging` (path without query strings, method, status, duration, `correlationId` in MDC), verified by unit and `testApplication` tests for echo/generation/sanitization and log output formatting.

## 4. RFC 9457 Error Contract & StatusPages

- [x] 4.1 Implement `core/http/` (`ErrorCode`, `FieldError`, `ProblemDetails`, `ApiException`, `StatusPages` handlers for `ApiException`, `BadRequestException`/`ContentTransformationException`, `404`, `405`, and unhandled `Throwable`) and verify with `testApplication` tests asserting `application/problem+json`, `correlationId` parity, field errors, and zero stack-trace leakage.

## 5. Health Probes & Startup Wiring

- [x] 5.1 Implement `ReadinessCheck` functional interface, `GET /health/ready` with `READINESS_TIMEOUT_MS` timeout enforcement, update `AppDependencies` and `Application.kt` to wire `AppConfig` and `ReadinessCheck`, and verify with `HealthRoutesTest` covering `/health/live` and `/health/ready` (healthy, unhealthy, exception, timeout).

## 6. Documentation & Full Verification

- [x] 6.1 Update `docs/agents/BACKEND.md` with #287 configuration keys, logging/privacy rules, health probe routes, and RFC 9457 error code catalog, and verify `openspec validate feat-287-backend-service-baseline`, `.\gradlew.bat ktlintFormat`, and `.\gradlew.bat :backend:ktlintCheck :backend:detekt :backend:build` all pass cleanly.

## Workflow follow-up

- Sync delta specs and archive `feat-287-backend-service-baseline` after all tasks and verification checks pass.
- Commit all changes locally on `feat/287-backend-service-baseline` and hand off to `@verifier`.
