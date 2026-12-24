# Tasks

## 1. Base Setup & Docs

- [x] 1.1 Branch `feat/293-account-deletion-and-export` from `feat/292-google-apple-account-linking` (`dff317f`).
- [x] 1.2 Review `docs/BACKUP_FORMAT.md` (`schemaVersion = 2` record envelope) and update `docs/design/privacy-and-data-protection.md` and `docs/design/privacy-policy-v2-draft.md` with `/account/delete` and final #293 export/deletion contracts.
- [x] 1.3 Create and strictly validate OpenSpec change `feat-293-account-deletion-and-export`.

## 2. Backend Implementation (`:backend`)

- [x] 2.1 Add optional `GOOGLE_WEB_CLIENT_ID` to `AppConfig.kt` and rate limiters (`accountExport`, `accountDelete`, `webAccountDelete`) to `AccountRateLimiters`.
- [x] 2.2 Add `AccountDeletionParticipant` and `AccountExportContributor` interfaces plus `BACKUP_FORMAT.md`-compatible export DTOs (`exportVersion = 1`, `backup.schemaVersion = 2`).
- [x] 2.3 Implement `AccountLifecycleService` (`exportAccount`, `deleteAccount`, `deleteAccountByVerifiedIdentity`) wired in `AppDependencies.kt`.
- [x] 2.4 Wire `GET /v1/account/export`, `DELETE /v1/account`, `GET /account/delete` (CSP + SameSite CSRF cookie/token + 12-month auto-purge notice), and `POST /account/delete` (CSRF constant-time compare + `GoogleIdTokenVerifier` + salted IP rate limit + safe zero-PII HTML).
- [x] 2.5 Add unit and Postgres 17 Testcontainers integration tests covering export shape (no secrets/hashes/PII), transactional hard-delete + cascade + revoked caller rejection, participant/contributor hooks, CSP/CSRF enforcement, and web deletion flow. Verify `:backend:ktlintCheck`, `:backend:detekt` (zero baseline), `:backend:assemble`, `:backend:compileTestKotlin`, and unit tests (note: Docker Desktop daemon stopped locally, so `@Tag("integration")` Postgres 17 Testcontainers execution and `:backend:koverVerify` await Docker start / CI after retargeting `main`).

## 3. Android Implementation (`:app`)

- [x] 3.1 Add `exportAccountData()` and `deleteCloudAccount()` to `CloudAccountApiClient`, `CloudAccountRepository`, `CloudAccountRepositoryImpl`, and domain use cases (ensuring `clearCloudAccount()` wipes Keystore + Block Store while leaving Room DB and Drive backup passphrase untouched).
- [x] 3.2 Update Settings -> Cloud Account UI with "Export cloud data" (SAF `CreateDocument` JSON writer on `Dispatchers.IO`) and "Delete cloud account" confirmation dialog carrying all 4 required disclosures from `docs/design/privacy-and-data-protection.md` Section 7.
- [x] 3.3 Add matching localized strings in `values/strings.xml` and `values-es/strings.xml`, debug previews in `src/debug/`, and comprehensive unit tests. Verify `:app:ktlintCheck`, `:app:detekt`, `:app:lintDebug`, `:app:testDebugUnitTest`, `:app:koverVerifyDebug`, and `:app:validateDebugScreenshotTest`.

## 4. Verification & PR

- [x] 4.1 Hand-review stacked diff against `feat/292-google-apple-account-linking`, sync/archive OpenSpec change, push branch, and open stacked PR targeting `feat/292-google-apple-account-linking`.
