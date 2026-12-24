# account-linking Specification

## Purpose

Defines optional Google and Apple OIDC identity linking, zero-PII backend storage, fresh-device account recovery sign-in, conflict-safe account switching and merging, and account summary retrieval.

## Requirements

### Requirement: Zero-PII linked identity storage and OIDC verification
The backend SHALL verify provider ID tokens (`google` via cached/rotating JWKS verifying `iss`, `aud` against `GOOGLE_OAUTH_CLIENT_IDS`, and `exp`; `apple` via a structured verifier seam rejecting unconfigured providers) and persist only the opaque verified `(provider, provider_subject)` pair in `linked_identities`. Email addresses, names, and profile metadata SHALL NOT be persisted on the backend or logged.

#### Scenario: Valid Google ID token links opaque subject only
- **WHEN** an authenticated client sends `POST /v1/account/link` with a valid Google ID token whose `aud` matches `GOOGLE_OAUTH_CLIENT_IDS`
- **THEN** the backend stores only `(account_id, 'google', sub)` in `linked_identities`, returns `200 OK` with `outcome = "LINKED"`, and never stores or logs the token's `email` or raw `idToken`

#### Scenario: Invalid or unconfigured provider token is rejected
- **WHEN** a client sends an expired, wrong-audience, wrong-issuer, or malformed ID token, or selects an unconfigured provider (`apple` or Google when `GOOGLE_OAUTH_CLIENT_IDS` is empty)
- **THEN** the backend rejects the request with a structured RFC 9457 `ProblemDetails` error without mutating account state

### Requirement: Conflict-safe account linking, switching, and merging
`POST /v1/account/link` (Bearer JWT, rate-limited per `accountId`) SHALL handle unlinked (`LINKED`), same-account (`ALREADY_LINKED`), empty-source cross-account (`SWITCHED`), data-bearing cross-account without confirmation (`409 ACCOUNT_MERGE_REQUIRED`), and confirmed cross-account merge (`MERGED`).

#### Scenario: Idempotent repeat link to same account
- **WHEN** a client links a provider identity already attached to its own `accountId`
- **THEN** the backend returns `200 OK` with `outcome = "ALREADY_LINKED"` without creating duplicate rows

#### Scenario: Silent switch when source account has no cloud data
- **WHEN** a client links a provider identity already attached to another `targetAccountId` and all `AccountMergeParticipant`s report no cloud data on the source account
- **THEN** the backend atomically switches the caller's device to `targetAccountId`, deletes the empty source account, and returns `200 OK` with `outcome = "SWITCHED"` and fresh tokens for `targetAccountId`

#### Scenario: Merge confirmation required when source account has cloud data
- **WHEN** a client links a provider identity attached to another `targetAccountId`, at least one `AccountMergeParticipant` reports cloud data on the source account, and `confirmMerge` is `false`
- **THEN** the backend mutates no state and responds with `409 Conflict` and RFC 9457 `ProblemDetails` (`code = "ACCOUNT_MERGE_REQUIRED"`, `retryable = false`)

#### Scenario: Confirmed merge atomically consolidates accounts
- **WHEN** the client retries `POST /v1/account/link` with `confirmMerge = true`
- **THEN** the backend executes participant merges and `merge_account_core(source, target)` atomically, removes the source account, and returns `200 OK` with `outcome = "MERGED"` and fresh tokens for `targetAccountId`

### Requirement: Fresh-device sign-in recovery and account summary
The backend SHALL expose `POST /v1/auth/sign-in` (unauthenticated, rate-limited by salted client IP hash) to recover an existing linked account onto a new device, and `GET /v1/account` (Bearer JWT, active device verified) to summarize linked providers and device count without exposing secrets or PII.

#### Scenario: Fresh-device sign-in recovers linked account
- **WHEN** an unauthenticated client sends `POST /v1/auth/sign-in` with a valid provider ID token matching an existing row in `linked_identities`
- **THEN** the backend resolves `accountId` via `resolve_account_by_linked_identity`, registers a new device under that account, and returns `200 OK` with fresh access and refresh tokens

#### Scenario: Fresh-device sign-in for unlinked identity returns 404
- **WHEN** an unauthenticated client sends `POST /v1/auth/sign-in` with a valid ID token that has no matching row in `linked_identities`
- **THEN** the backend responds with `404 Not Found` and RFC 9457 `ProblemDetails` (`code = "NOT_FOUND"`)

#### Scenario: Authenticated account summary omits secrets and PII
- **WHEN** an authenticated client with an active device calls `GET /v1/account`
- **THEN** the backend returns `200 OK` with `{ accountId, createdAt, linkedProviders, deviceCount }` and zero tokens, hashes, or emails
