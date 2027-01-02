## ADDED Requirements

### Requirement: Rate limiting for category invite endpoints
The backend SHALL enforce rolling-window rate limits across all invite API and web fallback endpoints: process-salted client IP keying for unauthenticated `POST /v1/invites/preview` and `GET /invite`, dual `accountId` plus process-salted client IP keying for authenticated `POST /v1/invites/redeem`, and `accountId` keying for owner invite creation, listing, and revocation endpoints.

#### Scenario: Unauthenticated preview and web fallback throttle by salted client IP
- **WHEN** a single client IP exceeds the rolling-window limit on `POST /v1/invites/preview` or `GET /invite`
- **THEN** subsequent requests from that IP receive `429 Too Many Requests` with `Retry-After >= 1` while other IPs remain unaffected and no raw IP is logged

#### Scenario: Redeem enforces both accountId and salted client IP limits
- **WHEN** a single caller exceeds either the per-account or per-IP rolling-window limit on `POST /v1/invites/redeem`
- **THEN** the backend responds with `429 Too Many Requests`, `Retry-After >= 1`, `code = "RATE_LIMITED"`, and `retryable = true`

#### Scenario: Owner invite management routes throttle by accountId
- **WHEN** an authenticated account exceeds the rolling-window limit on `POST`, `GET`, or `DELETE /v1/categories/{categoryUid}/invites`
- **THEN** only that `accountId` is throttled with `429 Too Many Requests` and other accounts remain unaffected
