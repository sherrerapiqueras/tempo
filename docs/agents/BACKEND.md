# BACKEND.md

Reference rules and architectural boundaries for the `:backend` runtime module (`backend/`).
Permitted by #277; scaffolded in #284.

## Module Boundaries

- **Plain JVM module:** `:backend` targets the **highest LTS JDK** via Gradle toolchain — currently
  **JDK 25 LTS** (independent of `:app`'s JDK 21 Android toolchain). It has **zero Android
  dependencies** — no Android SDK, AndroidX, Compose, Room, or Hilt.
- **Strict isolation from `:app`:** `:backend` must not depend on `:app`, and `:app` must not depend
  on `:backend`. The **OpenAPI contract** is the only coupling between them.
- **No shared multiplatform (KMP) module in 2.0:** This is a deliberate decision, not an oversight.
  API DTOs are duplicated on both sides and kept honest by the OpenAPI specification and contract
  tests. Extracting a shared KMP module (for example, to share domain/sync logic across native
  per-platform clients) is deferred to milestone **3.0**.
- **Base package:** `com.mandrecode.tempo.backend`.

## Architecture & Package Layout

`:backend` is a **modular monolith** — one deployable Ktor service backed by one PostgreSQL
database, organized into cross-cutting `core/` packages and cohesive `features/` slices (mirroring
`:app`'s layout):

```text
backend/
├── build.gradle.kts
├── detekt.yml                          # Pure Kotlin/Ktor detekt config (no Android/Compose overrides)
└── src/
    ├── main/
    │   ├── kotlin/com/mandrecode/tempo/backend/
    │   │   ├── Main.kt                 # Thin Netty embeddedServer entrypoint (excluded from Kover)
    │   │   ├── Application.kt          # Port parsing (resolvePort) + Application.module(deps)
    │   │   ├── AppDependencies.kt      # Plain manual composition root (no runtime DI framework)
    │   │   ├── core/                   # Cross-cutting infrastructure (config/, db/, http/, observability/)
    │   │   │   └── http/
    │   │   │       └── Plugins.kt      # ContentNegotiation, CallLogging, Routing installation
    │   │   └── features/               # Cohesive feature slices (health/, accounts/, sync/, sharing/)
    │   │       └── health/
    │   │           ├── dto/            # @Serializable HTTP DTOs (HealthResponse)
    │   │           └── routes/         # Ktor Route extensions (GET /health/live)
    │   └── resources/
    │       └── logback.xml             # SLF4J / Logback logging configuration
    └── test/
        └── kotlin/com/mandrecode/tempo/backend/
            ├── ApplicationPortTest.kt
            └── features/health/routes/
                └── HealthRoutesTest.kt
```

### Internal Boundaries & Dependency Wiring

- **Cross-feature isolation:** Features under `features/<name>/` communicate with other features
  only through explicit service interfaces and **never** query another feature's database tables
  directly.
- **Plain manual constructor wiring:** Wire all services, repositories, and shared configuration
  explicitly in `AppDependencies` and pass it into `Application.module(dependencies)`. Do not add a
  runtime DI container (Koin/Hilt/Guice). Tests pass test/fake `AppDependencies` directly into
  `testApplication { application { module(testDeps) } }`.

## Core Stack Baseline

- **Language & runtime:** Latest stable Kotlin (matching `libs.versions.toml`, currently `2.5.0`) on
  **JDK 25 LTS** via `kotlin { jvmToolchain(25) }`
- **Server framework:** Latest stable **Ktor** (`3.6.3`) with **Netty** (`ktor-server-netty`),
  `ContentNegotiation` (`kotlinx.serialization`), `Routing`, and `CallLogging` (`logback-classic`)
- **Packaging:** Standard Gradle `application` plugin (`mainClass = "com.mandrecode.tempo.backend.MainKt"`),
  supporting `./gradlew :backend:run` locally and `./gradlew :backend:installDist` for container builds
- **Datastore:** PostgreSQL with migration-managed schema (Exposed SQL DSL + HikariCP + Flyway +
  Row-Level Security, implemented in #286)
- **Date/Time:** `kotlin.time` and `kotlinx-datetime` (no `java.util.Date` or `java.time` in
  application logic, matching `:app` conventions)
- **Serialization:** `kotlinx.serialization`
- **Dependencies:** All versions live in `gradle/libs.versions.toml` — the version catalog stays the
  single source of truth across `:app` and `:backend`. Do not introduce libraries without approval.

## Commands

```bash
./gradlew :backend:build            # Compile, test, and package :backend
./gradlew :backend:test             # Run backend JUnit Jupiter tests
./gradlew :backend:run              # Start the Ktor Netty server locally (default port 8080; override via PORT)
./gradlew :backend:ktlintFormat     # Auto-fix formatting for backend sources
./gradlew :backend:ktlintCheck      # Verify formatting (plain-JVM `ktlint_official` rules, android = false)
./gradlew :backend:detekt           # Static analysis against backend/detekt.yml (zero baseline)
./gradlew :backend:koverVerify      # Enforce coverage thresholds (80% line, 70% branch)
./gradlew :backend:koverHtmlReport  # Generate HTML coverage report in backend/build/reports/kover/
./gradlew :backend:koverXmlReport   # Generate XML coverage report in backend/build/reports/kover/
bash scripts/ci/test-classify-changed-paths.sh  # Verify CI path-filtering classifier rules
```

## Shared Conventions & Android Exemptions

### Shared Kotlin rules (apply to `:backend`)

- Trailing commas in multi-line declarations
- `ktlint` formatting (`./gradlew ktlintFormat` before every commit; `:backend` runs with
  `android = false` and `ktlint_code_style = ktlint_official` under `[backend/**.{kt,kts}]` in
  `.editorconfig` so plain-JVM Kotlin rules apply)
- `detekt` static analysis against dedicated `backend/detekt.yml` (pure Kotlin/Ktor rules with
  standard `LongParameterList: 6` and no Android/Compose overrides) — **zero baseline**. Unlike
  `:app` (which carries a frozen legacy baseline), `:backend` is greenfield code and must never
  introduce a detekt baseline file or grow suppressions
- `kotlinx-datetime` and `kotlinx.serialization`
- Conventional Commits, branch naming, PR review loop, and OpenSpec workflow per [`AGENTS.md`](../../AGENTS.md)

### Android-only rules (do NOT apply to `:backend`)

`:backend` is exempt from Android-specific rules in `AGENTS.md` and the `:app` layer docs:
- Jetpack Compose, Material 3, `@Preview` source-set placement, screenshot tests
- Room entities, DAOs, KSP schema exports, SQLCipher
- `stringResource()` / Android localization parity (`values-*/strings.xml`)
- `kotlinx.collections.immutable` UI state wrappers
- Hilt DI and Android lifecycle / WorkManager / AlarmManager rules

## Privacy, Security & Operational Guardrails

- **Local-first, opt-in by default:** The backend serves opt-in cloud capabilities only. Never expand
  what leaves the device without updating [`docs/design/sync-boundary.md`](../design/sync-boundary.md)
  in the same PR.
- **No sensitive data in logs:** Never log user content (task titles, descriptions, category names),
  tokens, or credentials. Use structured logs with request correlation IDs.
- **Configuration & secrets:** Read configuration from environment variables, validate at startup,
  and fail fast on missing or invalid values. Never commit secrets to version control.
- **Consistent error contract:** Endpoints share a single machine-readable error format (RFC 9457
  `application/problem+json` planned in #287) so clients branch on stable error codes, never on human
  message strings. Unhandled exceptions return the error contract shape — never stack traces.
- **Health probes:** Liveness (`GET /health/live`) and readiness (`GET /health/ready`, reflecting
  database reachability in #287) are unauthenticated.

## Testing & Quality Gates

- **Test stack:** JUnit Jupiter (`useJUnitPlatform()` with `junit-bom`, `junit-jupiter`, and
  `testRuntimeOnly(libs.junit.platform.launcher)` for Gradle 9), Google Truth assertions, MockK,
  `kotlinx-coroutines-test`, and Ktor's `ktor-server-test-host` (`testApplication`).
- Unit tests cover routes, business logic, validation, and conflict/sync rules.
- Persistence and migration changes must be tested against real PostgreSQL (local stack and
  Testcontainers harness defined in #286), not mocked away.
- API endpoints must be verified against the OpenAPI contract so client and server DTOs cannot drift.
- **Coverage thresholds (Kover):** `:backend` enforces **80% line** and **70% branch** coverage via
  `./gradlew :backend:koverVerify` (matching `:app`). Only the thin Netty entrypoint
  `com.mandrecode.tempo.backend.MainKt` is excluded so `resolvePort` and `Application.module` stay
  measured.
- **Blocking CI pipeline & path filtering (#285):** `.github/workflows/ci.yml` uses a single
  workflow where `check-context` delegates changed-path classification to
  `scripts/ci/classify-changed-paths.sh` (tested by `scripts/ci/test-classify-changed-paths.sh`):
  - Backend-only changes (`backend/**`, `docker-compose*.yml`, `api/**`) run only `⚙️ Backend CI`
    (`backend-check` on JDK 25: zero-baseline detekt guard rejecting `backend/detekt-baseline.xml`,
    `:backend:ktlintCheck`, `:backend:detekt`, `:backend:build`, Kover HTML/XML reports, and
    `:backend:koverVerify`) and skip Android jobs.
  - Android-only changes (`app/**`, `benchmark/**`, `detekt.yml`, `version.txt`, `distribution/**`, Android
    scripts under `scripts/`) run only Android jobs (scoping Android ktlint to
    `:app:ktlintCheck :benchmark:ktlintCheck`) and skip `⚙️ Backend CI`.
  - Shared build/config/workflow/classifier files, any unclassified root file, `workflow_dispatch`,
    and unresolvable git diff bases conservatively run **both** halves.
  - Docs/OpenSpec/metadata-only changes skip heavy build jobs while still completing `✅ CI Status`.
  - `✅ CI Status` is the authoritative cross-stack merge gate enforcing every selected half.

## Versioning & Release Decoupling

Tempo uses a **three-track versioning model** so backend deployments never couple to Play Store
releases:

1. **Android app (`:app`)** — Automated SemVer managed by `release-please` (`version.txt`,
   `CHANGELOG.md`). `release-please-config.json` sets `"exclude-paths"` (`backend`,
   `docker-compose.yml`, `docs`, `openspec`, `api`) so backend commits never bump `version.txt` or
   appear in `CHANGELOG.md`.
2. **Backend service (`:backend`)** — Unversioned continuously deployed service identified by git
   commit SHA and OCI container digest.
3. **OpenAPI contract (`#31`)** — Manually maintained `info.version` in spec PRs alongside the
   `/v1` URL prefix.

**Shared catalog convention:** Because `gradle/libs.versions.toml` is shared with `:app` and not in
`release-please`'s `exclude-paths`, put backend dependency updates in `chore(#ID):` commits (hidden
from `CHANGELOG.md`) or separate them from `feat:`/`fix:` commits when needed.

## To Be Filled In During Phase 2 (#286–#287)

Update this document in the same PRs as the remaining Phase 2 issues land:
- Postgres access layer (Exposed + HikariCP + RLS), migration workflow (Flyway), and one-command
  local dev stack (`docker-compose.yml`) (#286)
- Typed environment configuration keys, structured JSON logging, `/health/ready` probe, and RFC 9457
  error code catalog (#287)
