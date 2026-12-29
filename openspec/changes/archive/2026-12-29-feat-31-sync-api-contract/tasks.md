## 1. OpenAPI Contract & Config

- [x] 1.1 Create `api/openapi.yaml` (OpenAPI 3.1.0, `info.version: 1.0.0`) covering Health, Accounts/Auth/Export/Delete, RFC 9457 `ProblemDetails` + 12 `ErrorCode` values, Delta Sync (`GET /v1/sync/pull`, `POST /v1/sync/push`), Sharing/Membership/Invites, and additive 2.0/2.1/3.0 entity schemas
- [x] 1.2 Create `api/redocly.yaml` and `api/README.md` documenting lint commands, manual `info.version` rules, and additive evolution rules

## 2. CI & Documentation

- [x] 2.1 Add pinned `@redocly/cli@2.99.0` OpenAPI validation step to `backend-check` in `.github/workflows/ci.yml`
- [x] 2.2 Update `docs/agents/BACKEND.md` and `docs/README.md` to reference `api/openapi.yaml` and the Redocly lint command

## 3. Verification, Review & Archive

- [x] 3.1 Validate `api/openapi.yaml` locally with `@redocly/cli@2.99.0` (0 errors, 0 warnings) and run `scripts/ci/test-classify-changed-paths.sh`
- [x] 3.2 Complete Review Loop verifying 1:1 parity against `:backend` DTOs/routes and governing design docs (`sync-boundary.md`, `conflict-resolution.md`)
- [x] 3.3 Sync delta specs to `openspec/specs/`, archive `feat-31-sync-api-contract`, push PR closing `#31`, and confirm all CI checks pass
