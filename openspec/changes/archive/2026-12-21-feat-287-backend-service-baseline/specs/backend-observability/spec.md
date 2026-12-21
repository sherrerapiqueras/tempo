# backend-observability Specification

## Purpose

Defines request correlation ID propagation and sanitization, privacy-preserving structured logging, and liveness/readiness health probes for the `:backend` service.

## ADDED Requirements

### Requirement: Request correlation ID validation, generation, and propagation
The `:backend` service SHALL propagate a correlation ID for every HTTP request via the `X-Request-Id` header and SLF4J MDC key `correlationId`. Incoming `X-Request-Id` values MUST be validated against a safe character set (`[A-Za-z0-9._-]`) and maximum length (128 characters) to prevent log injection; invalid or absent headers MUST be replaced with a newly generated UUID, and the effective ID MUST be returned on every HTTP response in `X-Request-Id`.

#### Scenario: Valid incoming X-Request-Id is preserved
- **WHEN** a client sends an HTTP request with header `X-Request-Id: req-abc_123.45`
- **THEN** the response includes header `X-Request-Id: req-abc_123.45` and request logs carry `correlationId=req-abc_123.45` in MDC

#### Scenario: Missing or unsafe X-Request-Id is replaced with a generated UUID
- **WHEN** a client sends an HTTP request with no `X-Request-Id` header, an overlong value (>128 chars), or a value containing newlines/spaces/control characters
- **THEN** the service ignores the unsafe value, generates a valid UUID, echoes that generated UUID in the response `X-Request-Id` header, and never writes the raw unsafe header into logs or responses

### Requirement: Structured JSON and pretty logging with privacy guardrails
The `:backend` service SHALL configure Logback to emit Cloud Logging-friendly JSON (`severity`, `message`, `logger`, `correlationId`) when `LOG_FORMAT=JSON` and human-readable console logs when `LOG_FORMAT=PRETTY`. HTTP call logging SHALL log only HTTP method, request path (excluding query strings), response status, duration, and `correlationId`, and MUST NEVER log query parameters, request/response bodies, credentials, tokens, or user content.

#### Scenario: HTTP call log omits query strings and sensitive data
- **WHEN** a client sends a request to `/health/live?token=secret-token&invite=abc`
- **THEN** the call log records the HTTP method, path `/health/live`, status code, duration, and correlation ID, and omits `token=secret-token` and `invite=abc`

### Requirement: Unauthenticated liveness and timeout-bounded readiness probes
The `:backend` service SHALL expose unauthenticated `GET /health/live` (returning `200 OK` `{"status":"ok"}` without touching external dependencies) and unauthenticated `GET /health/ready` backed by an injected `ReadinessCheck` bounded by `READINESS_TIMEOUT_MS`.

#### Scenario: Readiness probe returns 200 when check succeeds within timeout
- **WHEN** a client sends `GET /health/ready` and the injected `ReadinessCheck` returns `true` within `READINESS_TIMEOUT_MS`
- **THEN** the service responds with `200 OK`, `Content-Type: application/json`, and `{"status":"ready"}`

#### Scenario: Readiness probe returns 503 Problem Details when check fails or throws
- **WHEN** a client sends `GET /health/ready` and the injected `ReadinessCheck` returns `false` or throws an exception
- **THEN** the service responds with `503 Service Unavailable`, `Content-Type: application/problem+json`, `code = "SERVICE_UNAVAILABLE"`, `retryable = true`, and the request's `correlationId`

#### Scenario: Readiness probe returns 503 Problem Details when check times out
- **WHEN** a client sends `GET /health/ready` and the injected `ReadinessCheck` exceeds `READINESS_TIMEOUT_MS`
- **THEN** the service cancels the check and responds with `503 Service Unavailable`, `Content-Type: application/problem+json`, `code = "SERVICE_UNAVAILABLE"`, `retryable = true`, and the request's `correlationId`
