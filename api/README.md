# Tempo API Contract (`api/`)

Hand-written **OpenAPI 3.1.0** specification ([`openapi.yaml`](openapi.yaml)) serving as the single
source of truth across `:backend` (Ktor + PostgreSQL), `:app` (Android), and future 3.0 clients
(iOS `#6`, Web `#7`).

> **Why hand-written?** Generating the spec from server route annotations allows accidental contract
> drift during refactors. Every API change is reviewed directly in PRs against
> [`docs/design/sync-boundary.md`](../docs/design/sync-boundary.md) (`#278`),
> [`docs/design/conflict-resolution.md`](../docs/design/conflict-resolution.md) (`#29`), and
> [`docs/agents/BACKEND.md`](../docs/agents/BACKEND.md).

## Local Validation

```bash
npx --yes @redocly/cli@2.99.0 lint api/openapi.yaml --config=api/redocly.yaml
```

CI runs this exact pinned command inside `⚙️ Backend CI` (`.github/workflows/ci.yml`), and
`scripts/ci/classify-changed-paths.sh` classifies `api/**` as backend-only so Android CI is skipped
on spec-only PRs.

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
