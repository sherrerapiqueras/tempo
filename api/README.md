# Tempo API Contract (`api/`)

Hand-written **OpenAPI 3.1.0** specification ([`openapi.yaml`](openapi.yaml)) serving as the single
source of truth across `:backend` (Ktor + PostgreSQL), `:app` (Android), and future 3.0 clients
(iOS `#6`, Web `#7`).

> **Why hand-written?** Generating the spec from server route annotations allows accidental contract
> drift during refactors. Every API change is reviewed directly in PRs against
> [`docs/design/sync-boundary.md`](../docs/design/sync-boundary.md) (`#278`),
> [`docs/design/conflict-resolution.md`](../docs/design/conflict-resolution.md) (`#29`),
> [`docs/design/api-contract-strategy.md`](../docs/design/api-contract-strategy.md) (`#297`), and
> [`docs/agents/BACKEND.md`](../docs/agents/BACKEND.md).

## Local Validation & Contract Tests

```bash
npx --yes @redocly/cli@2.99.0 lint api/openapi.yaml --config=api/redocly.yaml
./gradlew :contract-test-support:test
./gradlew :backend:test --tests "*Contract*"
./gradlew testDebugUnitTest --tests "*ContractTest"
```

CI runs Redocly linting inside `⚙️ Backend CI` and executes `:contract-test-support`, `:backend`
server contract tests, and `:app` client contract tests in normal CI (no deployed environment
required). `scripts/ci/classify-changed-paths.sh` classifies `api/**` and `contract-test-support/**`
as **shared** so any spec or validator change triggers **both** Android and Backend CI.

DTOs on `:backend` and `:app` are intentionally **hand-written and contract-verified** rather than
generated from OpenAPI — see
[`docs/design/api-contract-strategy.md`](../docs/design/api-contract-strategy.md) for the full
rationale and milestone 3.0 guidance.

## Versioning & Evolution Rules

Tempo uses a **three-track versioning model** (`docs/agents/BACKEND.md`):
- `info.version` in `api/openapi.yaml` is maintained **manually** in spec PRs alongside the `/v1`
  URL prefix — completely decoupled from Android `release-please` SemVer (`version.txt`).
- **Additive changes only** within `/v1`: new optional fields, new enum values documented as
  extensible, or new endpoints bump the **minor** version (e.g. `1.0.0` → `1.1.0`); clarifications
  and doc fixes bump **patch** (`1.0.1`).
- **Breaking changes** require a new URL major version (`/v2`) and a **major** `info.version` bump.
- Milestone **2.1 Spaces** (`#324`) and **3.0 Full Account Sync** (`#276`, `#309`, `#310`) already
  have additive entity schemas declared in `components/schemas` (`SPACE`, `HABIT`, `HABIT_CHAIN`,
  `HABIT_COMPLETION`, `HABIT_CHAIN_MEMBER`, `FOCUS_SESSION`, `TASK_ATTACHMENT`, `USER_SETTINGS`).
  User-scoped `spaceUid` must **never** travel inside shared category payloads.
- Browser-only HTML routes (`GET`/`POST /account/delete` for Google Play web account-deletion
  compliance) are intentionally outside this JSON API contract.
