# account-deletion-export Specification

## Purpose

Defines transactional cloud account hard-deletion, `BACKUP_FORMAT.md`-compatible cloud data export, Phase 4/5 extension seams, and the Google Play public web account-deletion page (`/account/delete`) with strict CSP and CSRF protection.

## Requirements

### Requirement: Transactional cloud account hard-deletion
`DELETE /v1/account` (Bearer JWT, rate-limited per `accountId`, active caller device verified) SHALL execute all registered `AccountDeletionParticipant`s and hard-delete the caller's `accounts` row (cascading `devices` and `linked_identities`) in a single database transaction, returning `204 No Content`.

#### Scenario: Deleting an active account purges server records immediately
- **WHEN** an authenticated client with an active device calls `DELETE /v1/account`
- **THEN** all `AccountDeletionParticipant` hooks execute, the `accounts` row (along with all `devices` and `linked_identities`) is hard-deleted immediately, `204 No Content` is returned, and subsequent calls using prior access or refresh tokens fail with `401 Unauthorized`

#### Scenario: Revoked caller device cannot delete account
- **WHEN** a client calls `DELETE /v1/account` with a JWT belonging to a previously revoked device
- **THEN** the backend responds with `401 Unauthorized` and leaves the account intact

### Requirement: BACKUP_FORMAT-compatible cloud data export
`GET /v1/account/export` (Bearer JWT, rate-limited per `accountId`, active caller device verified) SHALL return `200 OK` JSON containing `exportVersion`, `exportedAt`, sanitized `account` metadata, sanitized `devices`, and a `BACKUP_FORMAT.md`-compatible `backup` envelope (`schemaVersion = 2`) populated by `AccountExportContributor`s, with zero tokens, token hashes, or PII.

#### Scenario: Exporting cloud account data omits secrets and PII
- **WHEN** an authenticated client calls `GET /v1/account/export`
- **THEN** the backend returns `200 OK` JSON with `exportVersion = 1`, `exportedAt`, `account: { accountId, createdAt, linkedProviders }`, `devices: [{ id, createdAt, lastSeenAt }]`, and `backup` (`schemaVersion = 2`, `categories`, `taskSections`, `tasks`, `habits`, `habitChains`, `habitChainMembers`, `settings`, `focusSessions`), containing zero refresh tokens, token hashes, emails, or client IPs

### Requirement: Public web account-deletion page with CSP and CSRF protection
The backend SHALL serve an unauthenticated self-contained HTML page at `GET /account/delete` with strict CSP headers, a `SameSite` CSRF cookie/token, in-app deletion and 12-month anonymous auto-purge instructions, and optional Google Sign-In verification (`GOOGLE_WEB_CLIENT_ID`). `POST /account/delete` (rate-limited by salted client IP hash) SHALL validate CSRF and verify the Google ID token server-side before executing the shared hard-delete service, echoing zero PII or tokens.

#### Scenario: GET /account/delete renders strict CSP and CSRF token
- **WHEN** a browser requests `GET /account/delete`
- **THEN** the backend returns `200 OK` `text/html` with `Content-Security-Policy`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `Cache-Control: no-store`, a `SameSite` CSRF cookie, and instructions covering in-app deletion and 12-month unlinked anonymous auto-purge

#### Scenario: POST /account/delete rejects missing or mismatched CSRF token
- **WHEN** a request submits `POST /account/delete` without a matching CSRF cookie and form token
- **THEN** the backend responds with `403 Forbidden` without resolving or deleting any account

#### Scenario: POST /account/delete deletes verified Google-linked account without echoing PII
- **WHEN** a request submits `POST /account/delete` with a valid CSRF token and a valid Google ID token matching an existing linked account
- **THEN** the backend deletes the account via the shared transactional hard-delete service and returns `200 OK` confirmation HTML containing zero email addresses, subjects, or tokens
