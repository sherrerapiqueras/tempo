# sync-contract-testing Specification

## Purpose

Verifies that Tempo's hand-written OpenAPI 3.1 contract (`api/openapi.yaml`), `:backend` HTTP responses (including RFC 9457 error responses), and `:app` client requests and response/error decoding remain strictly aligned in automated JVM tests without requiring a deployed environment.

## ADDED Requirements

### Requirement: OpenAPI 3.1 contract validator with actionable field-level diagnostics
The repository SHALL provide a test-only OpenAPI 3.1 validator backed by `api/openapi.yaml` that checks status codes, required headers, `Content-Type`, parameters, and JSON bodies using JSON Schema 2020-12 semantics with format assertions and polymorphic sync payload narrowing. Every failure SHALL name the HTTP operation, direction, schema name, exact field path or header, and violation reason.

#### Scenario: Missing or renamed field produces an actionable diagnostic
- **WHEN** a validated payload renames or omits a required field such as `tombstoneRetentionDays` or `rank`
- **THEN** validation fails with a diagnostic naming the HTTP operation, direction, schema name, exact JSON path (for example `$.tombstoneRetentionDays` or `$.changes[0].payload.rank`), and violation reason rather than a generic schema error

#### Scenario: Polymorphic sync payloads are narrowed accurately
- **WHEN** a `SyncPushRequest` mixes a `TASK` `UPSERT` mutation and a `TASK_SECTION` `DELETE` mutation
- **THEN** the `UPSERT` patch is validated strictly against `TaskPatch`, the `DELETE` mutation is validated strictly against `SyncDeleteMutation` (rejecting any unexpected `patch`), and any invalid field inside either item points to the exact nested field path

### Requirement: Server HTTP response and RFC 9457 error contract conformance
Server contract tests in `:backend` SHALL exercise real HTTP routes in-process (no deployed environment or external database) and verify status codes, required headers, `Content-Type`, and JSON bodies against `api/openapi.yaml` for all 12 RFC 9457 `ErrorCode` values, delta sync endpoints, health probes, and accounts/auth endpoints.

#### Scenario: All 12 ErrorCode responses conform to RFC 9457 ProblemDetails
- **WHEN** server contract tests trigger each of the 12 `ErrorCode` values (`INVALID_REQUEST`, `VALIDATION_FAILED`, `UNAUTHORIZED`, `FORBIDDEN`, `NOT_FOUND`, `CONFLICT`, `ACCOUNT_MERGE_REQUIRED`, `SYNC_CURSOR_EXPIRED`, `INBOX_NOT_SHAREABLE`, `RATE_LIMITED`, `INTERNAL_ERROR`, `SERVICE_UNAVAILABLE`)
- **THEN** every response returns `Content-Type: application/problem+json`, the declared HTTP status, a `ProblemDetails` JSON body conforming to `api/openapi.yaml`, `instance` without query string, `correlationId` matching the echoed `X-Request-Id` header, and `Retry-After >= 1` for `RATE_LIMITED`

#### Scenario: Sync pull and push responses conform across outcomes
- **WHEN** server contract tests invoke `GET /v1/sync/pull` (upserts, tombstones, pagination) and `POST /v1/sync/push` (`APPLIED`, `MERGED`, `TOMBSTONED`, and `REJECTED` item outcomes plus `400`/`401`/`409`/`410`/`422`/`429`/`500`/`503` errors)
- **THEN** every response status, header, `Content-Type`, and JSON body passes OpenAPI 3.1 contract validation with zero violations

#### Scenario: Health and accounts/auth endpoints conform including headers
- **WHEN** server contract tests invoke `/health/live`, `/health/ready`, `/v1/accounts`, `/v1/auth/refresh`, `/v1/auth/sign-in`, `/v1/account`, `/v1/account/link`, `/v1/account/devices`, `/v1/account/devices/{deviceId}`, and `/v1/account/export`
- **THEN** every response status, header (`Cache-Control: no-store`, `Content-Disposition`, `X-Content-Type-Options`, `X-Request-Id`), `Content-Type`, and body conforms to `api/openapi.yaml`

### Requirement: Client request, response, and error contract conformance
Client contract tests in `:app` SHALL run as JVM unit tests (no emulator or deployed environment) verifying outgoing requests against `api/openapi.yaml`, decoding of spec-conformant 2xx and RFC 9457 error responses (including `retryable` classification), and forward compatibility with additive future `entityType` values.

#### Scenario: Client push mutations and cloud requests conform to OpenAPI
- **WHEN** client contract tests serialize planned `CATEGORY`, `TASK_SECTION`, and `TASK` `UPSERT` and `DELETE` mutations and invoke sync and cloud account HTTP requests against an in-memory mock transport
- **THEN** every outgoing HTTP method, path, query parameter, `Content-Type`, and JSON request body (including omitting undeclared bodies such as on `POST /v1/accounts`) passes OpenAPI 3.1 validation

#### Scenario: Client handles RFC 9457 errors and additive entity types
- **WHEN** client contract tests feed spec-conformant `ProblemDetails` responses (covering retryable `429`/`500`/`503` and non-retryable `400`/`401`/`403`/`409`/`410`/`422`) and a `SyncPullResponse` containing an unknown future `entityType`
- **THEN** retryable and non-retryable errors map to the expected client error categories without infinite retry, `SyncItemError.errors` decodes cleanly, and the unknown `entityType` envelope deserializes without error

### Requirement: Deliberate contract mismatch detection
The contract test suites SHALL include negative tests that deliberately introduce contract violations — renamed field, missing required field, unexpected extra property, invalid enum value, wrong type, and missing/wrong header or `Content-Type` — and assert that validation fails with a diagnostic naming the exact offending field or header.

#### Scenario: Deliberate mismatch fails with exact field identifier
- **WHEN** a negative contract test mutates a single field (for example renaming `cursor` to `nextCursor`, injecting an undeclared `isDefault` field in `CategoryRecord`, or setting `status` to an invalid enum value) or omits `Cache-Control: no-store`
- **THEN** the validator rejects the payload and the failure message explicitly identifies the offending field path or header name

### Requirement: OpenAPI spec example self-validation
Every inline `example` and `examples` payload declared inside `api/openapi.yaml` SHALL be validated against its corresponding OpenAPI schema in automated JVM contract tests, complementing Redocly static linting.

#### Scenario: Every spec example validates against its declared schema
- **WHEN** the contract test suite iterates over `example` and `examples` entries in `api/openapi.yaml`
- **THEN** every entry validates cleanly with zero schema or format violations
