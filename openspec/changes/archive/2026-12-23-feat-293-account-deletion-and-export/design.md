## Context

Issue #293 completes the cloud account lifecycle built across #290 (anonymous accounts + tokens), #291 (E2EE Block Store transfer), and #292 (zero-PII Google/Apple account linking). It delivers GDPR portability (`GET /v1/account/export`), GDPR erasure (`DELETE /v1/account`), and Google Play's required public web account-deletion URL (`/account/delete`).

## Goals / Non-Goals

**Goals:**
- Provide a single transactional hard-delete path shared by `DELETE /v1/account` and `POST /account/delete`.
- Expose clean extension seams (`AccountDeletionParticipant`, `AccountExportContributor`) so Phase 4/5 shared-list tables plug in without redesigning account deletion or export.
- Return a `BACKUP_FORMAT.md`-compatible JSON export envelope (`schemaVersion = 2`) with zero secrets, token hashes, or PII.
- Serve a self-contained, CSP-locked, CSRF-protected HTML deletion page at `/account/delete` that verifies Google ID tokens server-side and echoes zero PII.
- Preserve 100% of local Room data and Drive backup passphrase when the user deletes their cloud account from Android.

**Non-Goals:**
- Implementing shared-list tables themselves (handled in Phase 4/5 via the participant/contributor interfaces).
- Adding email-based deletion magic links (Tempo stores zero email addresses per #292).
- Soft-deleting accounts or keeping audit logs containing user IDs/PII after erasure.

## Decisions

### 1. Extension Seams for Phase 4/5
- `interface AccountDeletionParticipant { suspend fun onAccountDeleting(accountId: UUID) }` — invoked synchronously inside the account-deletion flow before hard-deleting `accounts` (handles owned-list ownership transfer, sole-member list purge, and author anonymization). Defaults to `emptyList()` in `AppDependencies`.
- `interface AccountExportContributor { suspend fun contribute(accountId: UUID, builder: AccountExportBackupBuilder) }` — populates shared-list `categories`, `taskSections`, and `tasks` in the `backup` envelope (`schemaVersion = 2`, matching `docs/BACKUP_FORMAT.md` record conventions: `uid`, `createdAt`/`updatedAt` epoch millis, ISO-8601 local date-time strings, collections defaulting to empty). Defaults to `emptyList()` in `AppDependencies`.

### 2. Authenticated Export & Deletion Endpoints
- `GET /v1/account/export`:
  - Bearer JWT, rate-limited per `accountId`, verifies active caller device exists.
  - Response `200 OK` JSON:
    - `exportVersion`: `1`
    - `exportedAt`: UTC ISO-8601 instant
    - `account`: `{ accountId, createdAt, linkedProviders }`
    - `devices`: `[{ id, createdAt, lastSeenAt }]` (zero token hashes or refresh tokens)
    - `backup`: `{ schemaVersion: 2, appVersion: "backend", exportedAt: <local ISO date-time>, categories: [], taskSections: [], tasks: [], habits: [], habitChains: [], habitChainMembers: [], settings: null, focusSessions: [] }` (populated by `AccountExportContributor`s)
- `DELETE /v1/account`:
  - Bearer JWT, rate-limited per `accountId`, verifies active caller device exists.
  - Executes all `AccountDeletionParticipant.onAccountDeleting(accountId)` calls and hard-deletes the `accounts` row inside `inAccountTransaction(accountId)` (cascading `devices` and `linked_identities`).
  - Returns `204 No Content`. Subsequent requests using previously issued access/refresh tokens fail with `401 UNAUTHORIZED`.

### 3. Public Web Deletion Page (`/account/delete`)
- `GET /account/delete`:
  - Unauthenticated; sets a random `SameSite=Lax; HttpOnly` CSRF cookie (`Secure` outside `LOCAL`) and embeds the matching CSRF token in the HTML form.
  - Sets strict security headers:
    - `Content-Security-Policy`: `default-src 'none'; script-src 'self' https://accounts.google.com/gsi/client; style-src 'unsafe-inline' https://accounts.google.com/gsi/style; frame-src https://accounts.google.com/gsi/; connect-src https://accounts.google.com/gsi/; form-action 'self'; frame-ancestors 'none'; base-uri 'none'` (when `GOOGLE_WEB_CLIENT_ID` is blank, drops Google script/frame/connect sources to pure `'none'`).
    - `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `Cache-Control: no-store`.
  - Explains in-app deletion, the 12-month auto-purge policy for unlinked anonymous accounts, and renders the Google Identity Services sign-in button when `GOOGLE_WEB_CLIENT_ID` is configured (or a graceful unavailable notice otherwise).
- `POST /account/delete`:
  - Unauthenticated, rate-limited by process-salted SHA-256 client IP hash.
  - Accepts `application/x-www-form-urlencoded` (`csrfToken`, `idToken`).
  - Verifies CSRF cookie matches form `csrfToken` in constant time (`MessageDigest.isEqual`); rejects missing/mismatch with `403`.
  - Verifies Google ID token server-side via `GoogleIdTokenVerifier` (never trusts client-submitted account IDs or claims).
  - Resolves `accountId` via `resolve_account_by_linked_identity('google', subject)`.
  - If found, executes the same transactional hard-delete service.
  - Renders safe confirmation HTML (`200 OK` on deleted, `404` HTML on no linked account, `401`/`403`/`429`/`503` safe HTML) echoing **zero PII, emails, or tokens**.
- Environment config: optional `GOOGLE_WEB_CLIENT_ID` in `AppConfig` (defaults to `""`; when set, also accepted as a valid audience by `GoogleIdTokenVerifier` if not already included in `GOOGLE_OAUTH_CLIENT_IDS`, or validated alongside it).

### 4. Android In-App Export & Deletion Flow
- Settings → Cloud Account (when `account != null`):
  - **"Export cloud data"**: fetches `GET /v1/account/export` as raw JSON text, launches SAF `ActivityResultContracts.CreateDocument("application/json")` with suggested filename `tempo-cloud-export-<yyyyMMdd-HHmm>.json`, writes bytes off the main thread (`Dispatchers.IO`), shows success/error message.
  - **"Delete cloud account"**: opens confirmation dialog containing all 4 required disclosures from `docs/design/privacy-and-data-protection.md` Section 7:
    1. Local data on this device stays untouched.
    2. Shared lists only you belong to are permanently deleted from Tempo's servers.
    3. Shared lists you own with other members stay active and ownership transfers to another member.
    4. Tasks you added to others' shared lists remain without your account attached.
  - On `DELETE /v1/account` `204` success: calls `clearCloudAccount()` (clears `tempo_cloud_secret_prefs` + deletes `tempo_cloud_account_credential_v1` from Block Store), leaves Room DB and Drive backup passphrase (`tempo_backup_secret_prefs`) completely untouched, transitions UI cleanly back to local-only mode.

## Risks / Trade-offs

- **CSRF & Clickjacking on `/account/delete`** -> Mitigated with double-submit `SameSite=Lax` cookie + constant-time compare, `frame-ancestors 'none'`, `form-action 'self'`, `Cache-Control: no-store`, and strict CSP.
- **Unlinked anonymous accounts on uninstalled devices** -> Cannot be verified without a token; mitigated by the 12-month auto-purge rule stated transparently on `/account/delete` and in the Privacy Policy.
- **Accidental local data loss perception** -> Explicit confirmation dialog disclosures reassure users local Room data and Drive backup passphrase remain untouched.
