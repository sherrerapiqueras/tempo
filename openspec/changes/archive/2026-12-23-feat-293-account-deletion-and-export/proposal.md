## Why

GDPR data portability / erasure rights and Google Play's Account Deletion Policy require Tempo to ship both an in-app account deletion and data-export path and a public web deletion URL before any cloud-enabled build reaches production. Issue #293 completes the account lifecycle started in #290–#292 while preserving local-first data and zero-PII guarantees.

## What Changes

- **Account lifecycle extension points (`:backend`)**:
  - `AccountDeletionParticipant` interface executed inside the `DELETE /v1/account` transaction so Phase 4/5 shared-list tables plug in owned-list transfer, sole-member purge, and author anonymization.
  - `AccountExportContributor` interface populating shared-list sections of the `BACKUP_FORMAT.md`-compatible `backup` envelope in `GET /v1/account/export`.
- **Authenticated REST endpoints (`:backend`)**:
  - `GET /v1/account/export` (Bearer JWT, rate-limited per account, active caller device verified) -> `200 OK` JSON `{ exportVersion: 1, exportedAt, account: { accountId, createdAt, linkedProviders }, devices: [{ id, createdAt, lastSeenAt }], backup: { schemaVersion: 2, appVersion, exportedAt, categories, taskSections, tasks, habits, habitChains, habitChainMembers, settings, focusSessions } }` with zero token hashes, tokens, or PII.
  - `DELETE /v1/account` (Bearer JWT, rate-limited per account, active caller device verified) -> synchronously executes all `AccountDeletionParticipant`s and hard-deletes the account row (cascading `devices` and `linked_identities`) in one database transaction -> `204 No Content`.
- **Public Google Play web account-deletion page (`:backend`)**:
  - `GET /account/delete` (unauthenticated) -> self-contained HTML with strict CSP headers and a `SameSite` CSRF cookie/token, explaining in-app deletion, 12-month auto-purge for unlinked anonymous accounts, and offering Google Sign-In verification (`GOOGLE_WEB_CLIENT_ID` env config) to delete a linked account from the browser.
  - `POST /account/delete` (unauthenticated, rate-limited by salted client IP hash) -> validates CSRF token, verifies Google ID token server-side via `GoogleIdTokenVerifier`, resolves account via `resolve_account_by_linked_identity`, runs the same transactional hard-delete service, and renders safe confirmation HTML echoing zero PII or tokens.
- **Android Settings UI (`:app`)**:
  - Settings → Cloud Account adds **"Export cloud data"** (SAF `CreateDocument` JSON export) and **"Delete cloud account"** with a confirmation dialog displaying all required disclosures from `docs/design/privacy-and-data-protection.md` Section 7 (local data untouched, sole-member lists deleted from servers, multi-member owned lists transfer ownership, items in others' lists remain anonymized).
  - On deletion success: clear Keystore cloud credentials (`tempo_cloud_secret_prefs`) and Block Store cloud credential (`tempo_cloud_account_credential_v1`), leave local Room DB and Drive backup passphrase untouched, and return cleanly to local-only mode.
  - Full `values/` and `values-es/` string parity and `src/debug/` previews.
- **Privacy docs**: Update `docs/design/privacy-and-data-protection.md` and `docs/design/privacy-policy-v2-draft.md` with `/account/delete` and the final #293 export/deletion contracts.

## Capabilities

### New Capabilities
- `account-deletion-export`: Transactional account hard-deletion, `BACKUP_FORMAT.md`-compatible cloud data export, `AccountDeletionParticipant` / `AccountExportContributor` extension seams, and public CSRF/CSP-protected `/account/delete` web deletion page.

### Modified Capabilities
- `android-cloud-account`: Add in-app "Export cloud data" (SAF JSON export) and "Delete cloud account" confirmation dialog with privacy disclosures and clean return to local-only mode.

## Impact

- `:backend`: `AppConfig` (`GOOGLE_WEB_CLIENT_ID`), `AccountRateLimiters` (export/delete/webDelete), `AccountDeletionParticipant`, `AccountExportContributor`, `AccountLifecycleService`, DTOs for `GET /v1/account/export`, routes `GET /v1/account/export`, `DELETE /v1/account`, `GET /account/delete`, `POST /account/delete`, unit and Postgres 17 Testcontainers integration tests.
- `:app`: `features/cloud/` domain/data/presentation (export/delete API client methods, repository methods, use cases, ViewModel, UI + SAF `CreateDocument` launcher), `values/` + `values-es/` strings, debug previews, unit tests.
- Docs: `docs/design/privacy-and-data-protection.md`, `docs/design/privacy-policy-v2-draft.md`.
