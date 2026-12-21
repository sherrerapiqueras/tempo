# BACKEND.md

Reference rules and architectural boundaries for the `:backend` runtime module (`backend/`).
Permitted by #277; scaffolded in #284 (until #284 lands, `:backend` is not yet included in
`settings.gradle.kts`).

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

## Core Stack Baseline

- **Language & runtime:** Latest stable Kotlin (matching `libs.versions.toml`, currently 2.5.x) on
  **JDK 25 LTS**
- **Server framework:** Latest stable **Ktor** (currently 3.6.x) with `kotlinx.serialization`
  content negotiation, routing, and call logging
- **Datastore:** PostgreSQL with migration-managed schema (exact access library and migration tool
  settled and documented in #286)
- **Date/Time:** `kotlin.time` and `kotlinx-datetime` (no `java.util.Date` or `java.time` in
  application logic, matching `:app` conventions)
- **Serialization:** `kotlinx.serialization`
- **Dependencies:** All versions live in `gradle/libs.versions.toml` — the version catalog stays the
  single source of truth across `:app` and `:backend`. Do not introduce libraries without approval.

## Shared Conventions & Android Exemptions

### Shared Kotlin rules (apply to `:backend`)

- Trailing commas in multi-line declarations
- `ktlint` formatting (`./gradlew ktlintFormat` before every commit; blocking in CI)
- `detekt` static analysis — **zero baseline**. Unlike `:app` (which carries a frozen legacy
  baseline), `:backend` is greenfield code and must never introduce a detekt baseline file or grow
  suppressions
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
- **Health probes:** Liveness and readiness probes (readiness reflecting database reachability) are
  unauthenticated (#287).

## Testing & Quality Gates

- Unit tests cover business logic, validation, and conflict/sync rules.
- Persistence and migration changes must be tested against real PostgreSQL (local stack and test
  harness defined in #286), not mocked away.
- API endpoints must be verified against the OpenAPI contract so client and server DTOs cannot drift.
- Backend build, test, ktlint, detekt, and coverage thresholds run as blocking CI checks isolated
  from Android-only changes (#285).

## To Be Filled In During Phase 2 (#284–#287)

Once the module is scaffolded, update this document in the same PRs with:
- Exact package layout and layering inside `backend/src/main/kotlin/com/mandrecode/tempo/backend/` (#284)
- Backend Gradle commands (`:backend:build`, `:backend:test`, `:backend:detekt`, coverage task) (#284, #285)
- Postgres access layer, migration workflow, and one-command local dev stack (#286)
- Dependency wiring, configuration keys, health probe routes, and error code catalog (#287)
