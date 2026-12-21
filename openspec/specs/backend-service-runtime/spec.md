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
The backend service SHALL validate typed environment configuration (`AppConfig.fromEnv`) before binding its HTTP server, install request correlation (`CallId`), structured call logging (`CallLogging`), JSON content negotiation (`ContentNegotiation`), and RFC 9457 error handling (`StatusPages`), and serve unauthenticated health endpoints at `GET /health/live` and `GET /health/ready`.

#### Scenario: Liveness endpoint returns serialized JSON
- **WHEN** an HTTP client sends `GET /health/live` to the running service
- **THEN** the service responds with status `200 OK`, `Content-Type` matching `application/json`, an `X-Request-Id` header, and a JSON object containing `"status": "ok"`

#### Scenario: Local process startup on configured port
- **WHEN** the service is started via `./gradlew :backend:run` with default development configuration or overridden `PORT`
- **THEN** `AppConfig.fromEnv` validates the environment, binds the HTTP server to the configured port, and answers `GET /health/live` and `GET /health/ready` until shut down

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
