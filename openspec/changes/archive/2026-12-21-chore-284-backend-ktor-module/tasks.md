# Tasks

## 1. Gradle Module & Version Catalog Setup

- [x] 1.1 Add `kotlin-jvm` plugin, Ktor `3.6.3` server/test artifacts, `logback-classic` `1.6.10`, and JUnit Jupiter `6.1.3` (`junit-bom`, `junit-jupiter`, `junit-platform-launcher`) to `gradle/libs.versions.toml` and declare `kotlin-jvm` (`apply false`) in root `build.gradle.kts`, then verify Gradle resolves dependencies cleanly via `./gradlew :backend:dependencies --configuration compileClasspath`.
- [x] 1.2 Include `:backend` in `settings.gradle.kts`, scope `ktlint`'s `android` flag in root `build.gradle.kts` so `:backend` runs with `android.set(false)` while `:app` and `:benchmark` keep `android.set(true)`, and create `backend/build.gradle.kts` targeting JDK 25 LTS (`jvmToolchain(25)`), `application` plugin, `kotlinx-serialization`, JUnit Platform (`useJUnitPlatform()`), and zero-baseline `detekt` using root `detekt.yml`; verify `./gradlew :backend:compileKotlin :backend:detekt :backend:ktlintCheck` succeeds.

## 2. Modular-Monolith Ktor Service & Tests

- [x] 2.1 Implement the `:backend` modular-monolith entrypoint and HTTP baseline (`Application.kt` with Netty `embeddedServer`, `AppDependencies.kt` manual composition root, `core/http/Plugins.kt` installing `ContentNegotiation` with `kotlinx.serialization`, `CallLogging`, and `Routing`, and `backend/src/main/resources/logback.xml`) along with `features/health/dto/HealthResponse.kt` and `features/health/routes/HealthRoutes.kt` serving `GET /health/live` → `200 OK` `{"status":"ok"}`. Verify via `./gradlew :backend:classes`.
- [x] 2.2 Add JUnit Jupiter + Truth + `ktor-server-test-host` tests covering `GET /health/live` (status `200`, `application/json` content type, deserialized `HealthResponse("ok")`) and unknown routes (`404 Not Found`), and verify `./gradlew :backend:test` passes.

## 3. Backend Architecture Documentation

- [x] 3.1 Update `docs/agents/BACKEND.md` (and remove stale "until `#284` lands" wording in `AGENTS.md` / `docs/agents/TECH_STACK.md` if applicable) to record the concrete `:backend` package layout, modular-monolith cross-feature boundary rule, manual constructor wiring (`AppDependencies`), Netty + JUnit Jupiter + Truth + MockK conventions, and exact Gradle commands (`:backend:build`, `:backend:test`, `:backend:run`, `:backend:ktlintCheck`, `:backend:detekt`). Verify every documented command runs as written.

## 4. End-to-End & Isolation Verification

- [x] 4.1 Verify bidirectional isolation and full quality gates: confirm `:backend` has zero Android/`:app` dependencies and `:app` has zero `:backend` dependencies via `./gradlew :backend:dependencies` and `./gradlew :app:dependencies`, run `./gradlew ktlintFormat`, `./gradlew ktlintCheck`, `./gradlew :backend:build`, `./gradlew :backend:detekt`, `./gradlew :app:detekt`, and `./gradlew testDebugUnitTest` to confirm `:app` is unaffected.
- [x] 4.2 Smoke-test local server startup via `./gradlew :backend:run` (verifying `GET http://localhost:8080/health/live` returns `200 OK` with `{"status":"ok"}`, then cleanly stopping the process) and run `openspec validate chore-284-backend-ktor-module --strict`.

## Workflow follow-up

- Review the PR diff against `main` following the `AGENTS.md` review loop until clean.
- Update the task checklist and archive `chore-284-backend-ktor-module` with `openspec-archive-change` in the same PR before final CI verification.
