# backend-service-runtime Specification

## Purpose

Provides an isolated, plain-JVM backend service runtime module inside the monorepo that starts an HTTP server, serves serialized JSON endpoints, enforces strict separation from the Android application, and passes formatting and zero-baseline static analysis gates.

## Requirements

### Requirement: Isolated plain-JVM backend module
The repository SHALL include a `:backend` Gradle module targeting JDK 25 LTS that compiles and tests without any Android SDK, AndroidX, or `:app` dependency, and `:app` MUST NOT depend on `:backend`.

#### Scenario: Building the backend module in isolation
- **WHEN** `./gradlew :backend:build` is executed
- **THEN** the `:backend` module compiles, runs its test suite, and succeeds without requiring Android build tasks or Android libraries

#### Scenario: Enforcing bidirectional isolation from the Android app
- **WHEN** the Gradle dependency graphs of `:backend` and `:app` are inspected
- **THEN** `:backend` contains no dependency on `:app` or any Android artifact, and `:app` contains no dependency on `:backend`

### Requirement: HTTP server startup and JSON serialization
The backend service SHALL validate `AppConfig` and `DatabaseConfig`, initialize PostgreSQL via `DatabaseBootstrap`, bind the HTTP server with `AppDependencies.withDatabase`, install core HTTP plugins (`CallId`, `CallLogging`, `ContentNegotiation`, `StatusPages`), and serve health and live account endpoints.

#### Scenario: Liveness endpoint returns serialized JSON
- **WHEN** an HTTP client sends `GET /health/live` to the running service
- **THEN** the service responds with status `200 OK`, `Content-Type` matching `application/json`, an `X-Request-Id` header, and a JSON object containing `"status": "ok"`

#### Scenario: Local process startup on configured port
- **WHEN** the service is started via `./gradlew :backend:run` with `TEMPO_ENV=local` and default or overridden `PORT`
- **THEN** `AppConfig.fromEnv` and `DatabaseConfig.fromEnv` validate the environment, `DatabaseBootstrap.initialize` initializes the PostgreSQL pool and local-only migrations/seed fixtures, `AppDependencies.withDatabase` wires live account services and `DatabaseHealthCheck`, the server binds to the configured port, and `GET /health/live`, `GET /health/ready`, and account endpoints (`POST /v1/accounts`) are served until shut down

#### Scenario: Startup logs redact secrets
- **WHEN** the live backend runtime initializes from environment variables containing database URLs, passwords, JWT secrets, or token peppers
- **THEN** startup logs emit only `config.toSafeSummary()` and `databaseConfig.toString()`, with zero raw secret values or raw environment dumps

### Requirement: Idempotent persistence shutdown lifecycle
The live backend runtime SHALL close `DatabaseResources` idempotently across Ktor `ApplicationStopped`, JVM shutdown hook execution, dependency construction failures, and HTTP server startup failures.

#### Scenario: Startup or dependency construction failure closes database pool
- **WHEN** `AppDependencies.withDatabase(...)` throws after `DatabaseBootstrap.initialize` succeeds, or `embeddedServer(...).start(wait = true)` throws during startup
- **THEN** the runtime closes `DatabaseResources` once, unregisters the JVM shutdown hook when applicable, and rethrows the original failure

#### Scenario: Repeated shutdown triggers close database resources at most once
- **WHEN** `close()` is invoked multiple times (for example from `ApplicationStopped`, a JVM shutdown hook, and `finally`) or concurrently from multiple threads
- **THEN** the underlying `DatabaseResources.close()` is executed exactly once

### Requirement: Zero-baseline static analysis and formatting
The `:backend` module SHALL pass Kotlin formatting checks under plain-JVM `ktlint_official` rules and static analysis checks using the dedicated pure-Kotlin `backend/detekt.yml` configuration with zero baseline suppressions.

#### Scenario: Backend formatting check passes with plain-JVM rules
- **WHEN** `./gradlew :backend:ktlintCheck` is executed
- **THEN** all backend Kotlin sources pass ktlint formatting under `ktlint_official` plain-JVM rules without requiring Android-specific ktlint rules

#### Scenario: Backend static analysis passes with no baseline
- **WHEN** `./gradlew :backend:detekt` is executed
- **THEN** detekt validates all backend Kotlin sources against `backend/detekt.yml` with no baseline file and reports zero findings

### Requirement: Backend conventions documentation
The repository SHALL document the `:backend` modular-monolith layout, cross-feature boundaries, dependency wiring, testing stack, verification commands, PostgreSQL/RLS/Flyway/`docker compose` workflows, environment configuration keys, structured logging and privacy rules, health probe routes, and RFC 9457 error code catalog in `docs/agents/BACKEND.md`.

#### Scenario: Maintainer looks up backend architecture and commands
- **WHEN** a contributor or agent reads `docs/agents/BACKEND.md`
- **THEN** it specifies the exact package tree under `backend/src/main/kotlin/com/mandrecode/tempo/backend/`, the cross-feature service-interface boundary rule, manual constructor wiring, `#286` PostgreSQL/RLS/Flyway and `docker compose up` instructions, typed configuration keys, logging/privacy guardrails, `/health/live` and `/health/ready` behavior, the RFC 9457 `ErrorCode` catalog, JUnit Jupiter test conventions, and the exact `:backend` Gradle verification commands
