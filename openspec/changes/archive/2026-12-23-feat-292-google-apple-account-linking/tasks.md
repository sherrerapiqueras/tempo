# Tasks

## 1. Base Setup & Shared Files

- [x] 1.1 Branch `feat/292-google-apple-account-linking` from `feat/291-block-store-cloud-secrets` (`53bbb6c`).
- [x] 1.2 Add `androidx-credentials` (`1.6.0`), `androidx-credentials-play-services-auth` (`1.6.0`), and `googleid` (`1.2.1`) to `gradle/libs.versions.toml` and update `docs/agents/TECH_STACK.md`.
- [x] 1.3 Update `docs/design/privacy-and-data-protection.md` and `docs/design/privacy-policy-v2-draft.md` to lock zero email/PII storage on the backend.
- [x] 1.4 Create and strictly validate OpenSpec change `feat-292-google-apple-account-linking`.

## 2. Backend Implementation (`:backend`)

- [x] 2.1 Add `ErrorCode.ACCOUNT_MERGE_REQUIRED` (`409 Conflict`) and `GOOGLE_OAUTH_CLIENT_IDS` env configuration in `AppConfig.kt`.
- [x] 2.2 Add Flyway `V3__create_linked_identities.sql` (`linked_identities` table with RLS + `tempo_app` grants + `resolve_account_by_linked_identity` and `merge_account_core` `SECURITY DEFINER` functions with `SET search_path = public`).
- [x] 2.3 Implement `OidcTokenVerifier`, `GoogleIdTokenVerifier` (Nimbus JWKS caching/rotation, `iss`/`aud`/`exp` validation, opaque `sub`), `AppleIdTokenVerifier` seam, and `AccountMergeParticipant` interface.
- [x] 2.4 Implement linked-identity repository/service and routes: `GET /v1/account`, `POST /v1/account/link` (`LINKED`, `ALREADY_LINKED`, `SWITCHED`, `409 ACCOUNT_MERGE_REQUIRED`, `MERGED`), and `POST /v1/auth/sign-in` (rate-limited by salted IP hash; `404` when unlinked).
- [x] 2.5 Add unit and live Postgres 17 Testcontainers integration tests covering V3 migration, RLS isolation, `SECURITY DEFINER` resolve/merge functions, OIDC verification, all link outcomes, and sign-in recovery. Verify `:backend:ktlintCheck`, `:backend:detekt` (zero baseline), `:backend:build`, and `:backend:koverVerify`.

## 3. Android Implementation (`:app`)

- [x] 3.1 Wire `androidx-credentials`, `androidx-credentials-play-services-auth`, and `googleid` in `app/build.gradle.kts` and add `TEMPO_GOOGLE_WEB_CLIENT_ID` BuildConfig field (`""` default, `-Ptempo.googleWebClientId=...` override).
- [x] 3.2 Implement Credential Manager Google ID gateway, API client methods (`GET /v1/account`, `POST /v1/account/link`, `POST /v1/auth/sign-in`), repository flows, Block Store mirroring on sign-in/switch/merge, and local-only cached display label.
- [x] 3.3 Update Settings -> Cloud Account UI with optional Google linking button, fresh-device "Sign in with Google" recovery action, `ACCOUNT_MERGE_REQUIRED` confirmation dialog, debug previews in `src/debug/`, and full `values/` + `values-es/` string parity.
- [x] 3.4 Add unit tests for API client, repository, merge confirmation, Credential Manager gateway/fake, ViewModel, and zero network traffic when opted out. Verify `:app:ktlintCheck`, `:app:detekt`, `:app:lintDebug`, `:app:testDebugUnitTest`, `:app:koverVerifyDebug`, and `:app:validateDebugScreenshotTest`.

## 4. Verification & PR

- [x] 4.1 Hand-review stacked diff against `feat/291-block-store-cloud-secrets`, verify all checks green, push branch, and open stacked PR targeting `feat/291-block-store-cloud-secrets`.
