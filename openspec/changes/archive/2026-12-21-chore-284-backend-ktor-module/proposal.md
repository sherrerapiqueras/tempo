# Proposal

Originating issue: `#284` (`infra: create the backend Ktor module`, part of `#273` `epic: backend service scaffolding`; unblocked by `#277`).

## Why

Milestone 2.0 introduces optional cloud-backed shared lists, which requires a dedicated server-side runtime in this monorepo. Creating a minimal, isolated `:backend` Kotlin + Ktor module first establishes the build, runtime, static-analysis, testing, and modular-monolith conventions so CI (`#285`), PostgreSQL/migrations (`#286`), operational baseline (`#287`), container deployment (`#288`), and observability (`#289`) can build on a clean, verified foundation.

## What Changes

- Register a new plain-JVM Gradle module `:backend` (`backend/`) in `settings.gradle.kts`, targeting **JDK 25 LTS** via Gradle toolchain and Kotlin `2.5.0` from `gradle/libs.versions.toml`.
- Add Ktor `3.6.x` (Netty server engine, `ContentNegotiation` with `kotlinx.serialization`, `Routing`, `CallLogging`, `ktor-server-test-host`), `logback-classic`, `kotlin-jvm` plugin, and JUnit Jupiter (`junit-bom` + `junit-jupiter` + `junit-platform-launcher`) to `gradle/libs.versions.toml` as the single source of truth.
- Scaffold the modular-monolith layout under `backend/src/main/kotlin/com/mandrecode/tempo/backend/` with `core/` + `features/`, plain manual constructor wiring (`AppDependencies` passed into `Application.module(deps)`), and one trivial `GET /health/live` endpoint returning a serialized JSON response to prove startup and serialization.
- Apply `ktlint` (with `android = false` for `:backend`) and `detekt` (sharing root `detekt.yml` with **no baseline file**) to `:backend`, keeping `:app` and `:backend` strictly isolated with zero mutual dependencies.
- Update `docs/agents/BACKEND.md` with the concrete package layout, modular-monolith cross-feature boundary rule, dependency wiring convention, testing stack, and Gradle commands.

### Non-Goals

- Backend CI workflow jobs, path filtering, coverage thresholds, and `release-please` exclusions (`#285`).
- PostgreSQL schema, Exposed/HikariCP wiring, Flyway migrations, `docker-compose.yml`, and Testcontainers (`#286`).
- Full environment configuration validation, structured JSON production logging, DB readiness probe, and RFC 9457 error contract (`#287`).
- Container image / Dockerfile, Cloud Run / Neon staging deployment (`#288`), or observability / alerting (`#289`).
- Any shared Kotlin Multiplatform (KMP) module (explicitly deferred to milestone 3.0 per `#277`).

## Capabilities

### New Capabilities

- `backend-service-runtime`: Isolated plain-JVM Ktor modular-monolith runtime module (`:backend`) with Netty engine, JSON serialization, call logging, manual dependency wiring, liveness endpoint, JUnit Jupiter + Ktor test host harness, and zero-baseline static analysis.

### Modified Capabilities

<!-- None: no existing capability requirements change. -->

## Impact

- **Gradle build & catalog:** `settings.gradle.kts`, root `build.gradle.kts` (declaring `kotlin-jvm` plugin `apply false` and scoping `ktlint`'s `android` flag so `:backend` runs plain-JVM rules), `gradle/libs.versions.toml`, and new `backend/build.gradle.kts`.
- **New runtime module:** `backend/src/main/kotlin/com/mandrecode/tempo/backend/**`, `backend/src/main/resources/logback.xml`, and `backend/src/test/kotlin/com/mandrecode/tempo/backend/**`.
- **Documentation:** `docs/agents/BACKEND.md` (filling in the `#284` sections) and `AGENTS.md` / `docs/agents/TECH_STACK.md` only if needed to remove "until `#284` lands" placeholders.
- **No `:app` production code changes:** `:app` and `:benchmark` builds remain unaffected and have zero dependency on `:backend`.
