# Design

## Context

See [proposal.md](proposal.md) for motivation. Current repository state observed before planning:
- `api/openapi.yaml` is a hand-written **OpenAPI 3.1.0** spec (`info.version: 1.0.0`, 3,019 lines) using JSON Schema 2020-12 nullability (`type: [string, "null"]`), `additionalProperties: false` on every object DTO, `oneOf` + `discriminator` for `SyncPushMutation`, `anyOf` for `SyncEntityPatch`, and `oneOf` for `SyncRecordEnvelope.payload`. Redocly (`@redocly/cli@2.99.0`) already lints it in `⚙️ Backend CI`.
- `:backend` is plain JVM **JDK 25 LTS** (JUnit Jupiter 6.1.3, Ktor `3.6.3` `testApplication`, `kotlinx.serialization`, `ignoreUnknownKeys = false`, `explicitNulls = false` in `AppDependencies.defaultJson()`). Implemented routes: Health (`/health/live`, `/health/ready`), Accounts/Auth (`/v1/accounts`, `/v1/auth/refresh`, `/v1/auth/sign-in`, `/v1/account`, `/v1/account/link`, `/v1/account/devices`, `/v1/account/devices/{deviceId}`, `/v1/account/export`), and Sync (`GET /v1/sync/pull`, `POST /v1/sync/push`). Sharing/Invites (`#298`, `#299`) are specified in OpenAPI but not yet implemented.
- `:app` is Android **JDK 21** (JUnit 4.13.2, Ktor Client `MockEngine`, `kotlinx.serialization`). `SyncApiClient` uses `ignoreUnknownKeys = true` and `SyncJson.PUSH_WIRE` (`encodeDefaults = true`, `explicitNulls = false`) so `DELETE` omits `patch` while explicit `JsonNull` values stay inside `patch: JsonObject`.
- `:app` and `:backend` MUST NOT depend on each other (`docs/agents/BACKEND.md`, `AGENTS.md`). Neither uses KMP in 2.0.
- `scripts/ci/classify-changed-paths.sh` currently classifies `api/*` as **backend-only** (`run-android=false`), so a change to `api/openapi.yaml` skips `:app` tests.
- Two minor client-spec parity gaps exist today:
  1. `:app`'s `SyncItemErrorDto` omits optional `errors: List<FieldErrorDto>? = null` (present in `api/openapi.yaml` `SyncItemError` and `:backend`'s `SyncItemErrorDto`).
  2. `CloudAccountApiClient.createAccount()` sends `"{}"` with `Content-Type: application/json`, whereas `POST /v1/accounts` in `api/openapi.yaml` declares no `requestBody` and `:backend` reads none.
- `backend/Dockerfile` creates empty sibling subproject directories (`mkdir -p app benchmark`) so Gradle 9 evaluates `settings.gradle.kts` without requiring Android SDK inside the container.

## Goals / Non-Goals

**Goals:**
- Single OpenAPI 3.1 validation engine shared across `:backend` (JUnit 5, JDK 25) and `:app` (JUnit 4, JDK 21) without coupling `:app` and `:backend` or duplicating the spec.
- Exact, field-level actionable error messages on every failure (operation, direction, schema, JSON path, violation reason).
- Zero deployed environment and zero Docker dependency for contract suites (fast normal CI).
- Explicit, recorded ADR resolving generated vs. hand-written DTOs for 2.0 and guiding 3.0.
- Full coverage of RFC 9457 (`#287`) across all 12 `ErrorCode` values plus Sync, Health, and Accounts/Auth endpoints.

**Non-Goals:**
- Replacing hand-written DTOs with generated code.
- Adding a shared runtime KMP module in 2.0.
- Validating unimplemented Phase 5 Sharing/Invite endpoints (`#298`, `#299`) against routes (only their OpenAPI examples are self-validated for now).
- Live staging/production smoke tests.

## Decisions

### 1. Hand-written DTOs verified by contract tests (vs. OpenAPI code generation)
- **Chosen:** Keep **hand-written, idiomatic Kotlin DTOs** on `:backend` and `:app`, verified automatically by contract tests against `api/openapi.yaml`. Record this in `docs/design/api-contract-strategy.md` (linked from `api/README.md` and `docs/agents/BACKEND.md`).
- **Why over codegen:**
  - `:app` relies on custom privacy-redacting `toString()` on every DTO (zero accidental token/title/cursor leakage in logs).
  - `:app` intentionally models `entityType` as `String` (rather than a closed enum) so additive 2.1/3.0 values never crash older installed clients.
  - Sparse-patch semantics require `patch: JsonObject` preserving explicit `JsonNull` (for clearing nullable fields) separately from omitted keys — standard OpenAPI generators struggle with this distinction in `kotlinx.serialization`.
  - Codegen couples build tooling to generator templates/quirks, produces unidiomatic Kotlin diffs, and introduces no benefit while contract tests already catch drift on both sides.
- **3.0 inheritance rule:** When 3.0 adds iOS (`#6`) / Web (`#7`) or evaluates a shared KMP module, re-evaluate with clear criteria: keep hand-written DTOs for `:app`/`:backend` if KMP shares domain/DTO logic; consider OpenAPI generation for thin non-Kotlin clients (Swift/TypeScript) if they have no custom sparse-patch or redaction constraints.

### 2. Shared test-only module `:contract-test-support` + `com.networknt:json-schema-validator:3.0.9`
- **Chosen:** Add a non-runtime, plain-JVM auxiliary module `contract-test-support/` (permitted by `AGENTS.md`: "Auxiliary non-runtime modules ... are allowed when they target or support `:app` or `:backend` and do not contain production domain, data, or UI implementation"), targeting **JVM 21** (so both `:app` on JDK 21 and `:backend` on JDK 25 consume it via `testImplementation(project(":contract-test-support"))`), with zero JUnit4/JUnit5 dependency so either test runner can use it cleanly.
- **Why `com.networknt:json-schema-validator:3.0.9`:**
  - First-class **OpenAPI 3.1 / JSON Schema 2020-12** support via `Dialects.getOpenApi31()` and native YAML loading (`#/components/schemas/...`).
  - Format assertions supported (`uuid`, `uri`, `date`, `date-time`, `int64`).
  - **Rejected alternative:** Atlassian `swagger-request-validator` — incomplete OpenAPI 3.1 `type: [T, "null"]` support, heavier transitive stack tied to Swagger Parser 2.x/3.0 semantics, and noisy generic failure messages.
  - **Rejected alternative:** Duplicating validation helpers in `:app/src/test` and `:backend/src/test` — doubles maintenance and risks subtle drift between client and server validators.
- **Spec loading:** Pass `-Dtempo.openapi.specPath=<rootProject>/api/openapi.yaml` via Gradle `Test` task configuration in `:contract-test-support`, `:backend`, and `:app` so `api/openapi.yaml` is read directly from its single canonical path and never copied.

### 3. Domain-aware narrowing & actionable failure reporting
Raw JSON Schema validation of `oneOf` / `anyOf` produces noisy errors listing every non-matching branch. `OpenApiContractValidator` narrows polymorphic sync payloads first, then validates strictly against the exact target schema:
- `SyncPushMutation` → inspect `operation`:
  - `"UPSERT"` → validate against `SyncUpsertMutation`, then narrow `patch` by sibling `entityType` (`CATEGORY` → `CategoryPatch`, `TASK_SECTION` → `TaskSectionPatch`, `TASK` → `TaskPatch`, etc.).
  - `"DELETE"` → validate against `SyncDeleteMutation` (rejects any unexpected `patch`).
- `SyncRecordEnvelope` → validate envelope, then if `deleted == true` assert `deletedAt != null` and `payload == null`; if `deleted == false` validate `payload` strictly against `<entityType>Record` (e.g., `TaskRecord`).
- `SyncPushItemResult` → validate result, then if `status == "REJECTED"` assert `error != null` (validated against `SyncItemError`); otherwise if `record != null` validate it as a narrowed `SyncRecordEnvelope`.
- **Headers & status:** Verify HTTP status is declared under the operation's `responses`, `Content-Type` matches (ignoring charset parameter), every declared response header exists and matches its schema (`X-Request-Id` on all responses, `Cache-Control: no-store` where declared, `Retry-After` integer `>= 1` on `429`, `Content-Disposition` / `X-Content-Type-Options` on export).
- **Actionable failure format example:**
  ```text
  OpenAPI contract violation
    Operation : GET /v1/sync/pull (status 200)
    Direction : response
    Schema    : TaskRecord (via SyncPullResponse.changes[0].payload)
    Field     : $.changes[0].payload.rank
    Violation : required property 'rank' not found
  ```
- **Pure-Kotlin helper API:** Throws `AssertionError` with formatted violations (or returns structured `ContractValidationResult`) so it works identically under JUnit 4 (`:app`) and JUnit 5 (`:backend`).

### 4. Server & Client test harnesses (no deployed env, no Docker)
- **`:backend` (JUnit 5, Ktor `testApplication`):**
  - Mock service interfaces (`SyncService`, `AccountAuthService`, `AccountLinkingService`, `AccountLifecycleService`, `ReadinessCheck`) so every route, `StatusPages` handler, auth check, query parser, body-size guard, and rate limiter executes end-to-end without PostgreSQL or Testcontainers.
  - `ErrorContractConformanceTest`: asserts 1:1 parity between `ErrorCode.entries` and `api/openapi.yaml` `#/components/schemas/ErrorCode` (all 12 values), and executes HTTP calls triggering all 12 `ErrorCode` values (`ACCOUNT_MERGE_REQUIRED`, `SYNC_CURSOR_EXPIRED`, `INBOX_NOT_SHAREABLE`, `RATE_LIMITED`, etc.), verifying `application/problem+json`, `instance` without query string, `correlationId == X-Request-Id`, and `Retry-After`.
  - `SyncRoutesContractTest`: covers `GET /v1/sync/pull` (upserts, tombstones, pagination, `400`/`401`/`410`/`429`/`500`/`503`) and `POST /v1/sync/push` (`APPLIED`, `MERGED`, `TOMBSTONED`, `REJECTED` with `FieldError`, plus `400`/`401`/`409`/`410`/`422`/`429`/`500`/`503`).
  - `HealthAndAccountRoutesContractTest`: covers all remaining implemented endpoints (`/health/live`, `/health/ready`, `/v1/accounts`, `/v1/auth/refresh`, `/v1/auth/sign-in`, `/v1/account`, `/v1/account/link`, `/v1/account/devices`, `/v1/account/devices/{deviceId}`, `/v1/account/export`).
- **`:app` (JUnit 4, `MockEngine`):**
  - `SyncClientContractTest`: drives real `SyncPushPlanner` + `SparsePatchBuilder` + `SyncJson.PUSH_WIRE` + `SyncApiClient` through `MockEngine`, validating outgoing `POST /v1/sync/push` bodies (sparse patches, atomic groups, explicit `JsonNull` clears, `DELETE` without `patch`) and `GET /v1/sync/pull` query parameters against `api/openapi.yaml`; feeds spec-valid responses (including `SyncItemError.errors` and future `entityType = "SPACE"`) and RFC 9457 error bodies asserting retryable vs non-retryable classification.
  - `CloudAccountClientContractTest`: drives real `CloudAccountApiClient` through `MockEngine`, validating every outgoing request (`POST /v1/accounts` with no body, `refresh`, `sign-in`, `link`, `account`, `devices`, `revoke`, `export`, `delete`) and decoding of spec-valid success & `ProblemDetails` responses.
- **Data invariants & idempotency:** Contract validation verifies that `SyncPushRequest` carries `idempotencyKey` (UUID) and `1..100` mutations, atomic task groups (`Completion`, `Recurrence`, `Placement`) are serialized together by `SyncPushPlanner`, and `SyncRecordEnvelope.updatedAt` matches `payload.updatedAt` when live. No database or Android scheduler side effects execute in contract tests; all transaction boundaries stay isolated inside existing repository/engine suites.

### 5. Minor client-spec parity fixes
1. Add `val errors: List<FieldErrorDto>? = null` to `:app`'s `SyncItemErrorDto` (reusing `com.mandrecode.tempo.features.cloud.data.remote.FieldErrorDto`). Update `toString()` to keep details/field messages redacted (only logging error `code`, `retryable`, and optional count).
2. In `CloudAccountApiClient.createAccount()`, remove `contentType(ContentType.Application.Json)` and `setBody(EMPTY_JSON_OBJECT)` so `POST /v1/accounts` sends no request body, matching `api/openapi.yaml` and `:backend` (update existing `CloudAccountApiClientTest` if it asserts a body).

### 6. CI, path classifier, detekt/ktlint & Docker integration
- **`scripts/ci/classify-changed-paths.sh`:** Move `api/*` from the backend-only branch to the shared branch and add `contract-test-support/*` to the shared branch (`run-android=true`, `run-backend=true`). Update `scripts/ci/test-classify-changed-paths.sh` assertions accordingly.
- **`.github/workflows/ci.yml`:**
  - In `static-analysis` / `unit-test` (or a dedicated step in both Android and Backend CI — since `contract-test-support/**` runs both): run `:contract-test-support:ktlintCheck`, `:contract-test-support:detekt`, and `:contract-test-support:test` inside `backend-check` (and keep `:app`'s `testDebugUnitTest` running client contract tests, `:backend:build` running server contract tests).
  - Verify `contract-test-support` enforces zero detekt baseline (no `contract-test-support/detekt-baseline.xml`).
- **`build.gradle.kts` & `.editorconfig`:** Configure ktlint with `android.set(path != ":backend" && path != ":contract-test-support")` and apply `[contract-test-support/**.{kt,kts}] ktlint_code_style = ktlint_official` so plain-JVM formatting matches `:backend`.
- **`backend/Dockerfile` & `.dockerignore`:** Update `RUN mkdir -p app benchmark contract-test-support` in `backend/Dockerfile` and add `contract-test-support` to `.dockerignore` so OCI container builds remain unaffected. (Note: `backend/Dockerfile` runs `./gradlew :backend:installDist`, which does NOT resolve `testImplementation` dependencies.)

## Risks / Trade-offs

- **Spec edits now run both Android and Backend CI:** Adding `api/*` to the shared classifier increases CI minutes on spec-only PRs → **Mitigation:** Acceptable and necessary; skipping `:app` on `api/openapi.yaml` edits would defeat the core goal of `#297`.
- **Gradle 9 Docker build evaluates `settings.gradle.kts`:** Adding `:contract-test-support` without updating `backend/Dockerfile` would break container builds → **Mitigation:** Add `contract-test-support` to `mkdir -p` in `backend/Dockerfile` and `.dockerignore` in the same PR.
- **Unresolved `api/openapi.yaml` format nuances:** `com.networknt:json-schema-validator:3.0.9` with strict format assertions may flag subtle formatting issues in existing examples or timestamps (e.g., ISO-8601 instants vs local date-times) → **Mitigation:** Validate every inline example in `api/openapi.yaml` via automated self-tests and fix any real mismatch explicitly (without loosening format assertions blindly).
- **`:app` Kover thresholds unaffected:** Contract tests live in `src/test/` (and `:contract-test-support` is non-runtime test-only), so Kover excludes/thresholds on `:app` and `:backend` remain accurate.

## Open Questions (to confirm before applying)

1. **DTO strategy ADR (2.0 → 3.0):** Confirm keeping hand-written DTOs + contract tests (no OpenAPI codegen in 2.0) and recording the decision in `docs/design/api-contract-strategy.md`.
2. **New test-only dependency:** Confirm adding `com.networknt:json-schema-validator:3.0.9` (test scope only) to `gradle/libs.versions.toml` per `docs/agents/TECH_STACK.md`.
3. **Shared `:contract-test-support` module:** Confirm creating the non-runtime JVM 21 module (`testImplementation`-only) vs. duplicating validator code inside `:backend` and `:app`.
4. **Endpoint scope:** Confirm covering **all currently implemented endpoints** (Sync + RFC 9457 `#287` + Health + Accounts/Auth) vs. limiting to Sync + `#287` errors only.
5. **Minor `:app` parity fixes:** Confirm fixing both discovered gaps (`SyncItemErrorDto.errors` and removing `"{}"` from `CloudAccountApiClient.createAccount()`) in this PR.
