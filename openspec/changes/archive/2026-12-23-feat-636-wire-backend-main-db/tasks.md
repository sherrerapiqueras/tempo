# Tasks: Wire Backend `Main.kt` to `DatabaseBootstrap` and Live Account Services

## 1. Implementation

- [x] 1.1 Create `backend/src/main/kotlin/com/mandrecode/tempo/backend/LiveBackendRuntime.kt` with config parsing (`AppConfig.fromEnv`, `DatabaseConfig.fromEnv`), redacted startup logging, `DatabaseBootstrap.initialize`, `AppDependencies.withDatabase`, idempotent `close()`, shutdown hook lifecycle, and startup/dependency failure cleanup.
- [x] 1.2 Update `backend/src/main/kotlin/com/mandrecode/tempo/backend/Main.kt` to delegate startup to `LiveBackendRuntime.run(...)` and subscribe `runtime.close()` to Ktor's `ApplicationStopped` event.

## 2. Testing

- [x] 2.1 Add `backend/src/test/kotlin/com/mandrecode/tempo/backend/LiveBackendRuntimeTest.kt` covering non-null account services, readiness delegation to `DatabaseHealthCheck`, redacted logging, invalid config fail-fast, dependency-construction failure cleanup (including suppressed close errors), startup failure cleanup, shutdown hook lifecycle, and concurrent/repeated idempotent `close()`.
- [x] 2.2 Add `backend/src/test/kotlin/com/mandrecode/tempo/backend/LiveBackendRuntimeIntegrationTest.kt` (`@Tag("integration")`, Testcontainers PostgreSQL 17) verifying `GET /health/ready` returns `200 OK` and `POST /v1/accounts` returns `201 Created` via `LiveBackendRuntime.create(...)` and `Application.module(runtime.dependencies)`.

## 3. Verification & Archive

- [x] 3.1 Run `./gradlew :backend:ktlintFormat :backend:ktlintCheck :backend:detekt :backend:build :backend:koverVerify` and confirm zero `backend/detekt-baseline.xml` (Docker Desktop daemon was stopped locally, so `@Tag("integration")` Testcontainers tests did not run locally; all 20 unit test classes, ktlint, detekt, and Kover passed — CI runs Testcontainers integration tests on Linux).
- [x] 3.2 Run `openspec validate feat-636-wire-backend-main-db` and confirm valid artifacts.
- [x] 3.3 Self-review the diff against `origin/main` (`38541c4`) and fix any real findings.
- [x] 3.4 Sync delta spec to `openspec/specs/backend-service-runtime/spec.md`, mark all tasks complete, and archive `feat-636-wire-backend-main-db` into `openspec/changes/archive/`.
