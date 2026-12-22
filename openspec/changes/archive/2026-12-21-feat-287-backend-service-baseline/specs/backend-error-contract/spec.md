# backend-error-contract Specification

## Purpose

Defines the RFC 9457 `application/problem+json` HTTP error response contract, stable `ErrorCode` catalog, `ApiException` hierarchy, and global Ktor `StatusPages` error mapping for the `:backend` service.

## ADDED Requirements

### Requirement: RFC 9457 Problem Details response schema
All HTTP error responses from `:backend` SHALL use `Content-Type: application/problem+json` and serialize a `ProblemDetails` payload containing RFC 9457 standard fields (`type`, `title`, `status`, `detail`, `instance`) plus Tempo extension fields (`code`, `retryable`, `correlationId`, and optional `errors` of `FieldError` entries).

#### Scenario: ApiException maps directly to RFC 9457 ProblemDetails
- **WHEN** a route throws an `ApiException` (including validation errors with `FieldError` items)
- **THEN** `StatusPages` responds with the error code's HTTP status, `Content-Type: application/problem+json`, the corresponding `type`, `title`, `status`, `detail`, `instance` (request path without query string), `code`, `retryable`, `correlationId` matching `X-Request-Id`, and any `errors` entries

### Requirement: Stable ErrorCode catalog
Every machine-readable error code SHALL come from the `UPPER_SNAKE_CASE` `ErrorCode` enum defining its HTTP status, `https://tempo.mandrecode.com/errors/<slug>` type URI, human title, and default `retryable` flag.

#### Scenario: Initial catalog covers core HTTP, sync, and availability codes
- **WHEN** the `ErrorCode` catalog is inspected
- **THEN** it includes `INVALID_REQUEST`, `VALIDATION_FAILED`, `UNAUTHORIZED`, `FORBIDDEN`, `NOT_FOUND`, `CONFLICT`, `SYNC_CURSOR_EXPIRED`, `INBOX_NOT_SHAREABLE`, `RATE_LIMITED`, `INTERNAL_ERROR`, and `SERVICE_UNAVAILABLE`, each with its canonical HTTP status, type URI, title, and `retryable` flag

### Requirement: Consistent mapping of framework errors and unhandled exceptions
The `:backend` service SHALL map malformed client requests (`BadRequestException` / `ContentTransformationException`) to `400` `INVALID_REQUEST`, unmatched routes (`404`) to `NOT_FOUND`, unsupported methods (`405`) to `INVALID_REQUEST` with status `405`, and unhandled `Throwable` instances to `500` `INTERNAL_ERROR` (`retryable = true`) without leaking stack traces or internal messages.

#### Scenario: Unknown route returns 404 RFC 9457 ProblemDetails
- **WHEN** a client requests an unknown path such as `GET /does-not-exist`
- **THEN** the service responds with `404 Not Found`, `Content-Type: application/problem+json`, `code = "NOT_FOUND"`, `retryable = false`, `instance = "/does-not-exist"`, and `correlationId` matching the `X-Request-Id` response header

#### Scenario: Malformed JSON request body returns 400 RFC 9457 ProblemDetails
- **WHEN** a client sends an unparseable JSON payload to a JSON endpoint
- **THEN** the service responds with `400 Bad Request`, `Content-Type: application/problem+json`, `code = "INVALID_REQUEST"`, `retryable = false`, and `correlationId` matching `X-Request-Id`

#### Scenario: Unhandled exception returns sanitized 500 RFC 9457 ProblemDetails
- **WHEN** a route throws an unexpected `RuntimeException` containing sensitive internal text
- **THEN** the service logs the full exception server-side with `correlationId` and responds with `500 Internal Server Error`, `Content-Type: application/problem+json`, `code = "INTERNAL_ERROR"`, `retryable = true`, a generic safe `detail` that does not leak the exception message or stack trace, and `correlationId` matching `X-Request-Id`
