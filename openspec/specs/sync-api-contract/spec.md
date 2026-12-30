# sync-api-contract Specification

## Purpose

Defines the hand-written OpenAPI 3.1 contract (`api/openapi.yaml`) serving as the single source of truth across `:backend`, `:app`, and future clients for health probes, accounts/auth, RFC 9457 errors, delta sync, shared lists/invites, and additive 2.1/3.0 entity schemas.

## Requirements

### Requirement: Hand-written OpenAPI 3.1 single source of truth
The repository SHALL maintain a hand-written OpenAPI 3.1.0 specification at `api/openapi.yaml` with a manually maintained `info.version`, accompanied by `api/redocly.yaml` and `api/README.md`. Every operation SHALL define a unique `operationId`, `summary`, `tags`, `X-Request-Id` header support, and typed error responses.

#### Scenario: OpenAPI spec passes strict Redocly linting
- **WHEN** Redocly validates `api/openapi.yaml` with `api/redocly.yaml`
- **THEN** validation succeeds with zero errors, zero unresolved `$ref`s, zero unused components, and valid OpenAPI 3.1 nullability syntax

### Requirement: Exact parity with implemented backend endpoints and RFC 9457 errors
`api/openapi.yaml` SHALL accurately describe all implemented health (`GET /health/live`, `GET /health/ready`), account/auth (`POST /v1/accounts`, `POST /v1/auth/refresh`, `POST /v1/auth/sign-in`, `GET /v1/account`, `POST /v1/account/link`, `GET /v1/account/devices`, `DELETE /v1/account/devices/{deviceId}`, `GET /v1/account/export`, `DELETE /v1/account`), and RFC 9457 `ProblemDetails` contracts including all 12 `ErrorCode` values.

#### Scenario: ProblemDetails and ErrorCode match backend error contract
- **WHEN** a contributor compares `api/openapi.yaml` against `core/http/ProblemDetails.kt` and `core/http/ErrorCode.kt`
- **THEN** every `ErrorCode` enum value, HTTP status mapping, and `ProblemDetails` field matches verbatim

### Requirement: Delta sync pull and push contract with conflict-resolution guarantees
`api/openapi.yaml` SHALL define `GET /v1/sync/pull` (opaque cursor, `limit` `1..500`, optional `fullResync`) and `POST /v1/sync/push` (`idempotencyKey` UUID, optional `cursor`, `1..100` sparse-patch mutations, per-item `APPLIED | MERGED | TOMBSTONED | REJECTED` outcomes), enforcing 180-day stale-cursor rejection (`410 SYNC_CURSOR_EXPIRED`), atomic field groups, fractional `rank`, `spawnEpoch`, and server-side `+5 min` clock clamping.

#### Scenario: Stale cursor returns 410 forcing full resync
- **WHEN** a client sends an incremental pull or push carrying a cursor older than the 180-day tombstone window
- **THEN** the contract specifies `410 Gone` with `application/problem+json` and `code = "SYNC_CURSOR_EXPIRED"`

#### Scenario: Push returns per-item outcomes for partial progress
- **WHEN** a client submits a push batch with an idempotency key and sparse mutations
- **THEN** the response reports individual outcomes (`APPLIED`, `MERGED`, `TOMBSTONED`, or `REJECTED`) per `(uid, entityType)` so journal entries retire independently

### Requirement: Shared category membership and expiring invite contract
`api/openapi.yaml` SHALL define category sharing/unsharing, membership management, leave, invite lifecycle, unauthenticated invite preview (`POST /v1/invites/preview`), and `BearerAuth`-protected redemption (`POST /v1/invites/redeem`) with bearer tokens in JSON bodies rather than URL paths.

#### Scenario: Inbox sharing is rejected and invite previews leak no contents
- **WHEN** a client requests sharing for Inbox `uid` `00000000-0000-4000-8000-000000000001` or previews an invite token via `POST /v1/invites/preview`
- **THEN** sharing returns `422` `INBOX_NOT_SHAREABLE`, and unauthenticated invite preview returns only category display metadata, role, and expiry without tasks, members, or PII, with `Cache-Control: no-store`

#### Scenario: Invite endpoints preserve anti-enumeration and prevent caching
- **WHEN** a client submits an unknown, expired, revoked, or exhausted invite token to `POST /v1/invites/preview` or `POST /v1/invites/redeem`
- **THEN** both endpoints return `404 Not Found` uniformly, `409 Conflict` is reserved for callers who are already members/owners, and token-issuing or private responses send `Cache-Control: no-store`

### Requirement: Additive schema coverage for 2.1 Spaces and 3.0 full account sync
`api/openapi.yaml` SHALL specify `SyncEntityType`, record, and sparse-patch schemas for 2.0 (`CATEGORY`, `TASK_SECTION`, `TASK`), 2.1 (`SPACE`), and 3.0 (`HABIT`, `HABIT_CHAIN`, `HABIT_COMPLETION`, `HABIT_CHAIN_MEMBER`, `FOCUS_SESSION`, `TASK_ATTACHMENT`, `USER_SETTINGS`). Shared `CategoryRecord` payloads MUST omit local `id`, `isDefault`, and user-scoped `spaceUid`.

#### Scenario: Future entity types extend sync without breaking v1 clients
- **WHEN** 2.1 Spaces or 3.0 full account sync enables additional `SyncEntityType` values
- **THEN** existing `SyncRecordEnvelope`, `SyncEntityPatch`, and v1 endpoints already define their schemas without requiring a breaking contract redesign

### Requirement: Hand-written idiomatic DTOs verified by contract tests
The repository SHALL keep **hand-written, idiomatic Kotlin DTOs** in `:backend` and `:app` verified by automated OpenAPI 3.1 contract tests, rather than generating DTO models from `api/openapi.yaml` in milestone 2.0. This decision SHALL be recorded in `docs/design/api-contract-strategy.md` and referenced from `api/README.md` and `docs/agents/BACKEND.md` so milestone 3.0 inherits the rationale explicitly when evaluating shared KMP or multi-platform client generation (iOS, Web).

#### Scenario: Contract strategy ADR documents trade-offs and 3.0 guidance
- **WHEN** a contributor consults `docs/design/api-contract-strategy.md` or `api/README.md`
- **THEN** the document states why hand-written DTOs verified by contract tests were chosen over OpenAPI code generation for 2.0 (idiomatic privacy-redacting `toString()`, forward-compatible string `entityType` on clients, explicit `JsonNull` sparse-patch handling, zero codegen churn) and defines the criteria for revisiting generation or KMP in 3.0
