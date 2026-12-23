## Why

Anonymous device accounts (#290) and Block Store secret transfer (#291) let users participate in shared lists with zero sign-up friction, but users who lose their phone, disable Block Store, switch platforms (Android <-> future iOS), or lack a device lock screen need an optional way to recover their cloud account. Adding optional Google (and an Apple-ready seam) identity linking while storing zero email or PII on the backend enables cross-device and cross-platform recovery without compromising Tempo's privacy posture.

## What Changes

- **Zero-PII linked identity schema (`V3__create_linked_identities.sql`)**: Add `linked_identities` with `UNIQUE (provider, provider_subject)` and `UNIQUE (account_id, provider)`, `ENABLE` + `FORCE ROW LEVEL SECURITY` scoped to `app_current_account_id()`, DML grants to `tempo_app`, and narrow `SECURITY DEFINER` SQL functions (`resolve_account_by_linked_identity`, `merge_account_core`) owned by `tempo_migrator` with `SET search_path = public`.
- **OIDC token verification & merge seams (`:backend`)**: Add `OidcTokenVerifier` with `GoogleIdTokenVerifier` (Nimbus JWKS caching/rotation, verifying `iss`, `aud` against `GOOGLE_OAUTH_CLIENT_IDS`, `exp`, returning opaque `sub`), an `AppleIdTokenVerifier` seam cleanly rejecting unconfigured providers with a structured error, and an `AccountMergeParticipant` interface (`hasCloudData`, `mergeInto`) for Phase 4/5 shared-list tables.
- **Account linking, recovery & merge routes (`:backend`)**:
  - `GET /v1/account` (Bearer JWT, verifies calling device exists) returning `{ accountId, createdAt, linkedProviders, deviceCount }`.
  - `POST /v1/account/link` (Bearer JWT, rate-limited per account) handling `LINKED`, idempotent `ALREADY_LINKED`, silent `SWITCHED` when source has no cloud data, `409 ACCOUNT_MERGE_REQUIRED` when source has cloud data and `!confirmMerge`, and atomic `MERGED` when `confirmMerge == true`.
  - `POST /v1/auth/sign-in` (unauthenticated, rate-limited by IP hash) recovering an existing linked account onto a fresh device (`404 NOT_FOUND` if unlinked).
- **Android Credential Manager & Settings UI (`:app`)**: Add Credential Manager (`1.6.0`) and Google ID (`1.2.1`) dependencies, `TEMPO_GOOGLE_WEB_CLIENT_ID` BuildConfig (`""` default, `-Ptempo.googleWebClientId=...` override), optional Google linking button in Settings -> Cloud Account, fresh-device "Sign in with Google" recovery action, `ACCOUNT_MERGE_REQUIRED` confirmation dialog, and local-only cached display label (never sent to backend), all gated behind `FeatureFlag.CLOUD_ACCOUNT` with full `en`/`es` string parity.
- **Privacy documentation & version catalog**: Add `androidx-credentials`, `androidx-credentials-play-services-auth`, and `googleid` to `gradle/libs.versions.toml`; update `docs/agents/TECH_STACK.md`, `docs/design/privacy-and-data-protection.md`, and `docs/design/privacy-policy-v2-draft.md` to lock zero email/PII storage on the backend.

## Capabilities

### New Capabilities
- `account-linking`: Optional Google/Apple OIDC account linking, fresh-device recovery sign-in, account switching, conflict-safe account merging, `GET /v1/account`, and zero-PII identity storage.

### Modified Capabilities
- `backend-postgres-persistence`: Extend migration-managed schema and RLS rules with `linked_identities` (`V3__create_linked_identities.sql`) and narrow `SECURITY DEFINER` helpers owned by `tempo_migrator`.
- `android-cloud-account`: Add optional Google account linking, fresh-device sign-in recovery, merge confirmation UX, and device-local cached display label behind `FeatureFlag.CLOUD_ACCOUNT`.

## Impact

- `:backend`: `ErrorCode.ACCOUNT_MERGE_REQUIRED`, `AppConfig` (`GOOGLE_OAUTH_CLIENT_IDS`), `V3__create_linked_identities.sql`, `OidcTokenVerifier`, `GoogleIdTokenVerifier`, `AppleIdTokenVerifier`, `AccountMergeParticipant`, linked-identity repository, `GET /v1/account`, `POST /v1/account/link`, `POST /v1/auth/sign-in`, unit and Testcontainers integration tests.
- `:app`: `app/build.gradle.kts` (`TEMPO_GOOGLE_WEB_CLIENT_ID`, Credential Manager & Google ID deps), `features/cloud/` domain/data/presentation, `infrastructure/cloud/` Credential Manager gateway, `values/` + `values-es/` strings, debug previews, unit tests.
- Shared/Docs: `gradle/libs.versions.toml`, `docs/agents/TECH_STACK.md`, `docs/design/privacy-and-data-protection.md`, `docs/design/privacy-policy-v2-draft.md`.
