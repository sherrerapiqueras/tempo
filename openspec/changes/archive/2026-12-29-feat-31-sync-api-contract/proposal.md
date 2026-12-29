## Why

Milestone 2.0 introduces optional cloud sync and shared lists between `:backend` (Ktor + PostgreSQL) and `:app` (Android), with future 3.0 clients (iOS `#6`, Web `#7`). Without a hand-written API contract, server routes, client models, and conflict-resolution rules can drift silently during implementation. Issue `#31` (part of `#275`) defines the hand-written OpenAPI 3.1 contract as the single source of truth unblocking `#296`, `#297`, `#294`, `#298`, and `#299`.

## What Changes

- Add hand-written OpenAPI 3.1.0 specification at `api/openapi.yaml` (`info.version: 1.0.0`, manually maintained alongside the `/v1` path prefix) covering:
  - Implemented health probes (`GET /health/live`, `GET /health/ready`) and account/auth/export/delete endpoints matching `:backend` verbatim.
  - RFC 9457 `ProblemDetails` (`application/problem+json`) and all 12 `ErrorCode` values from `core/http/ErrorCode.kt`.
  - Delta sync endpoints (`GET /v1/sync/pull` with opaque monotonic cursor + `limit` default 100 / max 500 + `fullResync`, and `POST /v1/sync/push` with `idempotencyKey`, stale-cursor rejection, max 100 mutations/batch, and per-item outcomes `APPLIED | MERGED | TOMBSTONED | REJECTED`).
  - Category sharing, membership role management, leave, and expiring/revocable invite endpoints (`POST /v1/invites/preview` safe preview, `BearerAuth`-protected `POST /v1/invites/redeem`, with bearer tokens carried in JSON bodies rather than URL paths).
  - Full entity schemas for 2.0 (`CATEGORY`, `TASK_SECTION`, `TASK`), additive 2.1 (`SPACE`, user-scoped only), and additive 3.0 (`HABIT`, `HABIT_CHAIN`, `HABIT_COMPLETION`, `HABIT_CHAIN_MEMBER`, `FOCUS_SESSION`, `TASK_ATTACHMENT`, `USER_SETTINGS`).
- Add `api/redocly.yaml` and `api/README.md` documenting local linting, manual `info.version` evolution, and additive-only compatibility rules.
- Add pinned `@redocly/cli@2.99.0` validation step to `backend-check` (`⚙️ Backend CI`) in `.github/workflows/ci.yml` (`api/**` already triggers `run-backend=true`).
- Reference `api/openapi.yaml` and the Redocly lint command in `docs/agents/BACKEND.md` and `docs/README.md`.

## Capabilities

### New Capabilities
- `sync-api-contract`: Hand-written OpenAPI 3.1 contract defining Tempo's health, account/auth, RFC 9457 error, delta sync, sharing/invite endpoints, and additive 2.0/2.1/3.0 entity schemas.

### Modified Capabilities
- `backend-ci-pipeline`: Adds blocking OpenAPI 3.1 contract linting via pinned `@redocly/cli` and `api/redocly.yaml` inside `⚙️ Backend CI`.

## Impact

- New files: `api/openapi.yaml`, `api/redocly.yaml`, `api/README.md`.
- Modified files: `.github/workflows/ci.yml`, `docs/agents/BACKEND.md`, `docs/README.md`, and `backend/src/main/kotlin/.../AccountRoutes.kt` (+ route tests) to emit `Cache-Control: no-store` on account/auth responses for 1:1 contract parity.
- Zero changes to `:app`, Gradle dependencies, or `libs.versions.toml`.
- Unblocks `#296` (sync pull/push endpoints), `#297` (contract tests), `#294` (Android sync engine), `#298`, and `#299`.
