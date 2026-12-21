# Design

See [`proposal.md`](proposal.md) for motivation and scope, and [`specs/backend-service-runtime/spec.md`](specs/backend-service-runtime/spec.md) for externally observable requirements.

## Context

Phase 0 (`#277`, `#279`, `#280`, `#29`) established the monorepo guardrails in `AGENTS.md`, `openspec/config.yaml`, `docs/agents/BACKEND.md`, and `docs/design/backend-hosting.md`:
- `:backend` is a plain-JVM service targeting **JDK 25 LTS** (independent of `:app`'s JDK 21 Android build) using Kotlin `2.5.0` and latest stable Ktor (`3.6.x`).
- `:app` and `:backend` have zero mutual Gradle dependencies; the OpenAPI contract (`#31`) is the only coupling, and no shared KMP module exists in 2.0.
- The root `build.gradle.kts` currently applies `org.jlleitschuh.gradle.ktlint` to all `subprojects` with `android.set(true)`, and `gradle.properties` enables `org.gradle.configuration-cache=true`.
- `settings.gradle.kts` already enables `org.gradle.toolchains.foojay-resolver-convention`, allowing Gradle to provision JDK 25 automatically when needed.

## Goals / Non-Goals

**Goals:**
- Establish a clean, minimal **modular monolith** layout for `:backend` that scales cleanly through `#285`–`#289` and Phase 3–5 sync/sharing features.
- Wire Ktor (`3.6.3`) with Netty, `ContentNegotiation` (`kotlinx.serialization`), `Routing`, and `CallLogging`, plus a trivial `GET /health/live` endpoint compatible with `#287`/`#288`'s probe path.
- Keep all versions in `gradle/libs.versions.toml` and maintain full Gradle configuration-cache compatibility.
- Configure `ktlint` (plain-JVM mode for `:backend`) and `detekt` (shared `detekt.yml`, zero baseline) and JUnit Jupiter + Truth + MockK + `ktor-server-test-host`.

**Non-Goals:**
- Database connectivity, environment config framework, RFC 9457 error handling, CI path filtering, or container packaging (all owned by `#285`–`#288`).
- Any changes to `:app` or `:benchmark` runtime behavior.

## Decisions

### 1. Modular Monolith with Feature-Sliced + `core/` Package Layout

**Decision:** Build `:backend` as a single deployable modular monolith organized into `core/` and `features/` under `backend/src/main/kotlin/com/mandrecode/tempo/backend/`:

```text
backend/src/main/kotlin/com/mandrecode/tempo/backend/
├── Application.kt              # main() Netty entrypoint + Application.module(deps)
├── AppDependencies.kt          # Plain manual composition root
├── core/
│   └── http/
│       └── Plugins.kt          # ContentNegotiation, CallLogging, Routing installation
└── features/
    └── health/
        ├── dto/
        │   └── HealthResponse.kt
        └── routes/
            └── HealthRoutes.kt # GET /health/live -> {"status":"ok"}
```

Future slices (`core/config/`, `core/db/`, `core/observability/`, `features/accounts/`, `features/sync/`, `features/sharing/`) slot cleanly into this tree. Cross-feature rule documented in `docs/agents/BACKEND.md`: features communicate through explicit service interfaces and never query another feature's database tables directly.

**Alternatives considered:**
- *Microservices from day one:* Rejected — Tempo's account deletion (`#293`) and sync merges (`#29`) need single-DB ACID transactions, and Cloud Run scale-to-zero penalizes service-to-service hops with chained cold starts and solo-maintainer ops overhead.
- *Flat horizontal packages (`routes/`, `service/`, `repository/`):* Rejected — grows crowded once auth, sync, and sharing arrive, and diverges from `:app`'s established `core/` + `features/` mental model.

### 2. Netty Server Engine (`ktor-server-netty`)

**Decision:** Use Netty (`io.ktor:ktor-server-netty:3.6.3`) via `embeddedServer(Netty, port = port) { module(dependencies) }`, reading `PORT` from `System.getenv("PORT")` with fallback `8080` (full typed `AppConfig` validation arrives in `#287`).

**Alternatives considered:**
- *CIO (`ktor-server-cio`):* Lighter footprint and marginally faster cold start, but HTTP/1.1 only with historically more HTTP edge-case quirks. Switching later is a 2-line change if cold-start measurements in `#288` ever warrant it.
- *Jetty:* Heavier memory footprint without compelling advantages for Ktor.

### 3. Plain Manual Constructor Wiring (No DI Framework)

**Decision:** Wire dependencies explicitly in `AppDependencies` and pass it into `Application.module(dependencies: AppDependencies = AppDependencies.default())`. Tests call `testApplication { application { module(testDeps) } }` with direct fakes/mocks.

**Alternatives considered:**
- *Koin / `ktor-server-di`:* Adds runtime resolution, extra dependencies, and startup overhead for a compact dependency graph. Manual wiring is compile-time safe, fast to boot on Cloud Run, and trivial to test.

### 4. Version Catalog & Gradle Module Configuration

**Decision:** Add the following entries to `gradle/libs.versions.toml`:
- Plugin: `kotlin-jvm = { id = "org.jetbrains.kotlin.jvm", version.ref = "kotlin" }` (declared `apply false` in root `build.gradle.kts`).
- Ktor `3.6.3`: `ktor-server-core`, `ktor-server-netty`, `ktor-server-content-negotiation`, `ktor-serialization-kotlinx-json`, `ktor-server-call-logging`, `ktor-server-test-host`.
- Logging: `logback-classic` (`1.6.10`) with a minimal `backend/src/main/resources/logback.xml` (structured JSON production logging is added in `#287`).
- Testing: `junit-bom` (`6.1.3`), `junit-jupiter`, and `junit-platform-launcher` (explicit `testRuntimeOnly` required by Gradle 9 for `useJUnitPlatform()`), reusing existing `truth`, `mockk`, and `kotlinx-coroutines-test` catalog entries.
- `backend/build.gradle.kts` applies `kotlin-jvm`, `kotlin-serialization`, `application`, and `detekt`, configures `kotlin { jvmToolchain(25) }`, sets `application { mainClass.set("com.mandrecode.tempo.backend.ApplicationKt") }`, and configures `detekt` against root `detekt.yml` with **no baseline**.
- Root `build.gradle.kts` scopes `ktlint`'s `android` flag so Android modules keep `android.set(true)` while `:backend` uses `android.set(false)` (either via `android.set(path != ":backend")` or plugin-presence wiring compatible with Gradle configuration cache).

**Alternatives considered:**
- *JUnit 4 (matching `:app`):* Rejected — JUnit Jupiter is the JVM/Ktor/Testcontainers standard (`@Nested`, `@ParameterizedTest`, clean Testcontainers integration in `#286`), while keeping Truth and MockK preserves assertion/mocking consistency across `:app` and `:backend`.
- *Ktor Gradle plugin (`io.ktor.plugin`):* Unnecessary for `#284`; standard Gradle `application` plugin gives `./gradlew :backend:run` and `./gradlew :backend:installDist` (which `#288`'s layered Dockerfile will use directly) with fewer plugin couplings.

### 5. Liveness Endpoint Path (`GET /health/live`)

**Decision:** Expose `GET /health/live` returning `200 OK` and `{"status":"ok"}` (`@Serializable data class HealthResponse(val status: String)`). Using `/health/live` immediately aligns with `docs/design/backend-hosting.md` and `#287` so the trivial proof-of-life endpoint evolves in place rather than getting renamed later.

## Risks / Trade-offs

- **[JDK 25 availability on developer machines / CI]** → `settings.gradle.kts` already includes `foojay-resolver-convention`, so Gradle auto-downloads JDK 25 when absent locally; `#285` will install JDK 25 explicitly in GitHub Actions for fast cached runs.
- **[Gradle 9 + JUnit Platform launcher]** → Gradle 9 no longer injects `junit-platform-launcher` implicitly; explicitly declaring `testRuntimeOnly(libs.junit.platform.launcher)` alongside `platform(libs.junit.bom)` prevents `Failed to load JUnit Platform` failures.
- **[Detekt 2.0 alpha compatibility on plain JVM + Kotlin 2.5.0]** → `:app` already runs `dev.detekt` `2.0.0-alpha.8` with Kotlin `2.5.0`; verifying `./gradlew :backend:detekt` directly during implementation catches any JVM-only plugin config differences immediately.
- **[`ktlint` `subprojects {}` `android.set(true)` in root `build.gradle.kts`]** → Setting `android.set(false)` for `:backend` prevents Android-specific ktlint checks from failing on plain JVM backend code while preserving existing `:app` and `:benchmark` behavior.
