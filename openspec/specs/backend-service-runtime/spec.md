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
The backend service SHALL start an HTTP server locally, log incoming requests, negotiate JSON content, and serve an unauthenticated liveness endpoint at `GET /health/live` returning HTTP `200 OK` with `application/json` payload `{"status":"ok"}`.

#### Scenario: Liveness endpoint returns serialized JSON
- **WHEN** an HTTP client sends `GET /health/live` to the running service
- **THEN** the service responds with status `200 OK`, `Content-Type` matching `application/json`, and a JSON object containing `"status": "ok"`

#### Scenario: Local process startup on configured port
- **WHEN** the service is started via `./gradlew :backend:run` with default or overridden `PORT`
- **THEN** the HTTP server binds to the configured port and answers `GET /health/live` until shut down

### Requirement: Zero-baseline static analysis and formatting
The `:backend` module SHALL pass Kotlin formatting checks under plain-JVM `ktlint_official` rules and static analysis checks using the dedicated pure-Kotlin `backend/detekt.yml` configuration with zero baseline suppressions.

#### Scenario: Backend formatting check passes with plain-JVM rules
- **WHEN** `./gradlew :backend:ktlintCheck` is executed
- **THEN** all backend Kotlin sources pass ktlint formatting under `ktlint_official` plain-JVM rules without requiring Android-specific ktlint rules

#### Scenario: Backend static analysis passes with no baseline
- **WHEN** `./gradlew :backend:detekt` is executed
- **THEN** detekt validates all backend Kotlin sources against `backend/detekt.yml` with no baseline file and reports zero findings

### Requirement: Backend conventions documentation
The repository SHALL document the `:backend` modular-monolith package layout, cross-feature boundary rule, dependency wiring convention, testing stack, build/verification commands, PostgreSQL persistence layer (Exposed + HikariCP + RLS multi-tenancy rules), Flyway migration and local-seeding workflow, and `docker compose` local PostgreSQL database instructions in `docs/agents/BACKEND.md`.

#### Scenario: Maintainer looks up backend architecture and commands
- **WHEN** a contributor or agent reads `docs/agents/BACKEND.md`
- **THEN** it specifies the exact package tree under `backend/src/main/kotlin/com/mandrecode/tempo/backend/`, the cross-feature service-interface boundary rule, manual constructor wiring, JUnit Jupiter test conventions, the exact `:backend` Gradle verification commands, the `#286` PostgreSQL/RLS/Flyway rules, and how to boot the local PostgreSQL stack via `docker compose up`
