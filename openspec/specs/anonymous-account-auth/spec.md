# anonymous-account-auth Specification

## Purpose

Defines anonymous device account provisioning, stateless HS256 JWT access tokens with key rotation, RLS-scoped opaque refresh tokens with keyed hashing and replay-revoking grace-window rotation, and authenticated device listing and revocation endpoints for `:backend`.

## Requirements

### Requirement: Anonymous account creation
The backend SHALL allow an unauthenticated client to create a new anonymous account and register its initial device via `POST /v1/accounts` without requiring personal identifiers, returning an `accountId`, `deviceId`, short-lived access token, refresh token, and access-token expiration metadata.

#### Scenario: Creating a new anonymous account
- **WHEN** a client sends `POST /v1/accounts` within rate limits
- **THEN** the backend creates an `accounts` row and a `devices` row storing only the keyed hash of the refresh token, and returns `201 Created` with `accountId`, `deviceId`, `accessToken`, `refreshToken`, `tokenType` (`Bearer`), and `expiresAt`

#### Scenario: Account creation rate limit exceeded
- **WHEN** a client exceeds the configured unauthenticated rate limit for `POST /v1/accounts`
- **THEN** the backend returns `429 Too Many Requests` with RFC 9457 `ProblemDetails` (`code = "RATE_LIMITED"`, `retryable = true`) and a `Retry-After` header

### Requirement: Stateless HS256 JWT access tokens with key rotation
The backend SHALL issue 15-minute stateless HS256 JWT access tokens containing a `kid` header and claims `sub` (`accountId`), `did` (`deviceId`), `iss` (`"tempo-backend"`), `iat`, and `exp`, and SHALL verify tokens signed by either the active signing key or the optional previous signing key during rotation.

#### Scenario: Valid access token signed by active key
- **WHEN** a client calls a protected endpoint with `Authorization: Bearer <token>` signed with the active secret and unexpired `exp`
- **THEN** the backend accepts the request and binds the authenticated principal to the token's `accountId` and `deviceId`

#### Scenario: Valid access token signed by previous key during rotation
- **WHEN** a client calls a protected endpoint with a token whose `kid` matches the configured previous signing key and whose signature and claims are valid
- **THEN** the backend accepts the request so active sessions survive zero-downtime key rotation

#### Scenario: Missing, expired, malformed, or wrong-issuer access token
- **WHEN** a client calls a protected endpoint without a Bearer token or with an expired, tampered, unknown-`kid`, or wrong-issuer JWT
- **THEN** the backend responds with `401 Unauthorized` and RFC 9457 `ProblemDetails` (`code = "UNAUTHORIZED"`, `retryable = false`)

### Requirement: RLS-scoped opaque refresh tokens with keyed hashing
The backend SHALL issue non-expiring opaque refresh tokens formatted as `tmp_rt_<accountId>_<deviceId>_<32-byte-base64url>`, persist only their HMAC-SHA256 digest keyed with the server pepper, and compare digests in constant time inside an account-scoped transaction under PostgreSQL RLS.

#### Scenario: Refreshing strictly inside the account RLS boundary
- **WHEN** a client sends `POST /v1/auth/refresh` with a well-formed refresh token
- **THEN** the backend parses `accountId` and `deviceId` from the token prefix, executes device lookup and hash verification inside `inAccountTransaction(accountId)`, and rejects the token with `401 UNAUTHORIZED` if no matching device exists in that account scope

#### Scenario: Malformed refresh token rejected without cross-tenant lookup
- **WHEN** a client sends `POST /v1/auth/refresh` with a token that does not match the required prefix and UUID/entropy format
- **THEN** the backend returns `401 Unauthorized` with `ProblemDetails` (`code = "UNAUTHORIZED"`) without querying across tenants

### Requirement: Refresh token rotation with grace window and reuse revocation
On `POST /v1/auth/refresh`, matching the current token hash SHALL rotate to a new refresh token while retaining the old hash for a 5-minute grace window; matching the previous hash within the grace window SHALL issue a fresh rotation; matching the previous hash after the grace window SHALL revoke (delete) the device row and return `401 UNAUTHORIZED`.

#### Scenario: Normal refresh rotates token and sets grace window
- **WHEN** a client refreshes with the device's current refresh token
- **THEN** the backend issues a new `accessToken` and `refreshToken`, moves the prior hash to `previous_refresh_token_hash` with `previous_refresh_token_expires_at = now + 5m`, updates `last_seen_at`, and returns `200 OK`

#### Scenario: Concurrent retry within 5-minute grace window succeeds
- **WHEN** a client refreshes with `previous_refresh_token_hash` before `previous_refresh_token_expires_at`
- **THEN** the backend accepts the retry, rotates to a new token pair, updates `last_seen_at`, and returns `200 OK`

#### Scenario: Reused previous token after grace window revokes device
- **WHEN** a client presents `previous_refresh_token_hash` at or after `previous_refresh_token_expires_at`
- **THEN** the backend deletes the device row (revoking it) and returns `401 Unauthorized` with `ProblemDetails` (`code = "UNAUTHORIZED"`)

### Requirement: Authenticated device listing and revocation
The backend SHALL expose `GET /v1/account/devices` to list only the authenticated account's registered devices (with zero token hashes or secrets exposed) and `DELETE /v1/account/devices/{deviceId}` to revoke a device owned by the authenticated account, rate-limited per `accountId`.

#### Scenario: Listing devices for the authenticated account
- **WHEN** an authenticated client calls `GET /v1/account/devices`
- **THEN** the backend returns `200 OK` containing only that account's devices (`id`, `createdAt`, `lastSeenAt`, `isCurrent`) without exposing token hashes

#### Scenario: Revoking an owned device
- **WHEN** an authenticated client calls `DELETE /v1/account/devices/{deviceId}` for a device belonging to its own account
- **THEN** the backend deletes the device row and returns `204 No Content`, preventing subsequent refreshes for that device

#### Scenario: Revoking a nonexistent or other account's device
- **WHEN** an authenticated client calls `DELETE /v1/account/devices/{deviceId}` for an unknown UUID or a device owned by another account
- **THEN** RLS hides the foreign row and the backend returns `404 Not Found` with `ProblemDetails` (`code = "NOT_FOUND"`)

#### Scenario: Invalid deviceId path parameter
- **WHEN** an authenticated client calls `DELETE /v1/account/devices/not-a-uuid`
- **THEN** the backend returns `400 Bad Request` with `ProblemDetails` (`code = "INVALID_REQUEST"`)
