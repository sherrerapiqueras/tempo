# Tasks

## 1. Branch Setup & ADR Documentation

- [x] 1.1 Create branch `test/297-sync-contract-tests` from `origin/main` and verify `git status` is clean on the new branch
- [x] 1.2 Author `docs/design/api-contract-strategy.md` recording the explicit 2.0 decision (inherited by 3.0) to keep hand-written idiomatic Kotlin DTOs verified by OpenAPI 3.1 contract tests rather than generating models, and verify links from `api/README.md`, `docs/agents/BACKEND.md`, `docs/agents/TECH_STACK.md`, and `docs/README.md` resolve cleanly

## 2. Shared Test-Only Validator Module (`:contract-test-support`)

- [x] 2.1 Add `com.networknt:json-schema-validator:3.0.9` (test scope only) to `gradle/libs.versions.toml`, register `:contract-test-support` in `settings.gradle.kts`, update plain-JVM ktlint rules in `build.gradle.kts` and `.editorconfig`, create `contract-test-support/build.gradle.kts` (JVM 21 toolchain, zero Android/`:app`/`:backend` deps, zero detekt baseline), and verify `./gradlew :contract-test-support:compileKotlin` succeeds
- [x] 2.2 Implement `OpenApiContractValidator` backed by `Dialects.getOpenApi31()` and YAML loading from `-Dtempo.openapi.specPath`, covering status codes, `Content-Type`, required headers (`X-Request-Id`, `Cache-Control`, `Retry-After`, `Content-Disposition`, `X-Content-Type-Options`), domain-aware narrowing (`SyncPushMutation`, `SyncEntityPatch`, `SyncRecordEnvelope.payload`, `SyncPushItemResult`), and actionable field-level failure messages; verify via unit tests in `:contract-test-support`
- [x] 2.3 Add OpenAPI inline `example`/`examples` self-validation tests and deliberate-mismatch negative tests (renamed field, missing required field, unexpected property, invalid enum, wrong type, missing header) in `:contract-test-support`, and verify `./gradlew :contract-test-support:ktlintCheck :contract-test-support:detekt :contract-test-support:test` passes

## 3. Server Contract Tests (`:backend`)

- [x] 3.1 Wire `testImplementation(project(":contract-test-support"))` and `tempo.openapi.specPath` system property in `backend/build.gradle.kts` (without touching runtime dependencies), and verify `./gradlew :backend:compileTestKotlin` succeeds
- [x] 3.2 Add `ErrorContractConformanceTest` asserting 1:1 `ErrorCode.entries` parity with `api/openapi.yaml` and verifying RFC 9457 `ProblemDetails`, `application/problem+json`, `X-Request-Id == correlationId`, path-only `instance`, and `Retry-After` across all 12 `ErrorCode` values; verify with `./gradlew :backend:test --tests "*ErrorContractConformanceTest"`
- [x] 3.3 Add `SyncRoutesContractTest` covering `GET /v1/sync/pull` and `POST /v1/sync/push` (2xx outcomes `APPLIED`/`MERGED`/`TOMBSTONED`/`REJECTED` with `FieldError`, tombstones, pagination, `Cache-Control: no-store`, and declared error statuses) plus `HealthAndAccountRoutesContractTest` covering all remaining implemented Health and Accounts/Auth endpoints; verify with `./gradlew :backend:test --tests "*ContractTest"`
- [x] 3.4 Add deliberate-mismatch negative tests in `:backend` confirming a mutated response field or missing header fails with the exact field/header identifier, and verify with `./gradlew :backend:test`

## 4. Client Parity Fixes & Client Contract Tests (`:app`)

- [x] 4.1 Add optional `val errors: List<FieldErrorDto>? = null` to `:app`'s `SyncItemErrorDto` (with privacy-safe `toString()`) and remove the undeclared `"{}"` request body from `CloudAccountApiClient.createAccount()`; update affected unit tests and verify with `./gradlew testDebugUnitTest --tests "*SyncSnapshotsAndDtosTest" --tests "*CloudAccountApiClientTest"`
- [x] 4.2 Wire `testImplementation(project(":contract-test-support"))` and `tempo.openapi.specPath` system property in `app/build.gradle.kts` (test scope only), and verify `./gradlew :app:compileDebugUnitTestKotlin` succeeds
- [x] 4.3 Add `SyncClientContractTest` validating real outgoing requests from `SyncPushPlanner` + `SparsePatchBuilder` + `SyncJson.PUSH_WIRE` + `SyncApiClient` (sparse patches, atomic groups, explicit `JsonNull` clears, `DELETE` omitting `patch`, query params) and decoding of spec-conformant 2xx, RFC 9457 error (`retryable` vs non-retryable, `SyncItemError.errors`), and unknown 2.1/3.0 `entityType` responses; verify with `./gradlew testDebugUnitTest --tests "*SyncClientContractTest"`
- [x] 4.4 Add `CloudAccountClientContractTest` validating all outgoing requests and response/error decoding in `CloudAccountApiClient` (including `POST /v1/accounts` with empty body), plus deliberate-mismatch negative tests asserting actionable field-level failure messages; verify with `./gradlew testDebugUnitTest --tests "*CloudAccountClientContractTest"`

## 5. CI, Path Classifier & Docker Wiring

- [x] 5.1 Update `scripts/ci/classify-changed-paths.sh` so `api/*` and `contract-test-support/*` trigger both Android and Backend CI (`run-android=true`, `run-backend=true`), update `scripts/ci/test-classify-changed-paths.sh`, and verify `bash scripts/ci/test-classify-changed-paths.sh` passes
- [x] 5.2 Update `.github/workflows/ci.yml` to run `:contract-test-support:ktlintCheck`, `:contract-test-support:detekt` (with zero-baseline guard), and `:contract-test-support:test` in normal CI without any deployed environment, and update `backend/Dockerfile` (`mkdir -p app benchmark contract-test-support`) and `.dockerignore` (exclude `contract-test-support`)

## 6. Integration Verification

- [x] 6.1 Run `openspec validate test-297-sync-contract-tests`, `npx --yes @redocly/cli@2.99.0 lint api/openapi.yaml --config=api/redocly.yaml`, and `bash scripts/ci/test-classify-changed-paths.sh`, confirming zero errors
- [x] 6.2 Run `./gradlew ktlintFormat` followed by `./gradlew :contract-test-support:ktlintCheck :contract-test-support:detekt :contract-test-support:test`, `./gradlew :backend:ktlintCheck :backend:detekt :backend:build :backend:koverVerify`, and `./gradlew :app:ktlintCheck :app:detekt testDebugUnitTest koverVerifyDebug`, confirming all checks pass

## Workflow follow-up

- Complete the PR Review Loop (`AGENTS.md` → Review Loop) against `main`, fixing any real findings and re-running affected checks.
- Sync delta specs and archive `test-297-sync-contract-tests` using `openspec-archive-change` in the same PR before the final CI run.
- Open a pull request titled `test(#297): add OpenAPI 3.1 contract tests for spec, server, and client` targeting `main` with `Closes #297`, and confirm `✅ CI Status` is green.
