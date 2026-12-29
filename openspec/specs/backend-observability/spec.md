# backend-observability Specification

## Purpose

Defines request correlation ID propagation and sanitization, privacy-preserving structured logging, and liveness/readiness health probes for the `:backend` service.

## Requirements

### Requirement: Request correlation ID validation, generation, and propagation
The `:backend` service SHALL propagate a correlation ID for every HTTP request via the `X-Request-Id` header and SLF4J MDC key `correlationId`. Incoming `X-Request-Id` values MUST be validated against a safe character set (`[A-Za-z0-9._-]`) and maximum length (128 characters) to prevent log injection; invalid or absent headers MUST be replaced with a newly generated UUID, and the effective ID MUST be returned on every HTTP response in `X-Request-Id`.

#### Scenario: Valid incoming X-Request-Id is preserved
- **WHEN** a client sends an HTTP request with header `X-Request-Id: req-abc_123.45`
- **THEN** the response includes header `X-Request-Id: req-abc_123.45` and request logs carry `correlationId=req-abc_123.45` in MDC

#### Scenario: Missing or unsafe X-Request-Id is replaced with a generated UUID
- **WHEN** a client sends an HTTP request with no `X-Request-Id` header, an overlong value (>128 chars), or a value containing newlines/spaces/control characters
- **THEN** the service ignores the unsafe value, generates a valid UUID, echoes that generated UUID in the response `X-Request-Id` header, and never writes the raw unsafe header into logs or responses

### Requirement: Structured JSON and pretty logging with privacy guardrails
The `:backend` service SHALL emit Cloud Logging-friendly JSON (`timestamp`, `severity`, `message`, `logger`, `correlationId`, and `stack_trace`) when `LOG_FORMAT=JSON` and human-readable console logs when `LOG_FORMAT=PRETTY`. JSON output MUST restrict structured arguments to an explicit metric field allowlist and MUST drop unlisted MDC keys, unlisted structured arguments, query strings, bodies, credentials, tokens, and user content.

#### Scenario: HTTP call log omits query strings and sensitive data
- **WHEN** a client sends a request to `/health/live?token=secret-token&invite=abc`
- **THEN** the call log records the HTTP method, path `/health/live`, status code, duration, and correlation ID, and omits `token=secret-token` and `invite=abc`

#### Scenario: JSON encoder serializes only allowlisted metric fields and correlationId
- **WHEN** a log event carries allowlisted metric structured arguments, `correlationId` in MDC, an unlisted MDC key, and an unlisted structured argument
- **THEN** the encoded JSON contains `correlationId` and the allowlisted metric fields with native JSON types and omits both the unlisted MDC key and the unlisted structured argument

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

### Requirement: Privacy-preserving structured metric event emission
The `:backend` service SHALL expose a swappable metrics abstraction wired into application dependencies whose default implementation emits structured JSON metric events (`event_type = "metric"`) for sync accepted pushes, resolved conflicts, rejected batches, database pool snapshots, and database query durations. Events MUST carry only numeric counts/durations, booleans, error codes, or sanitized low-cardinality labels and MUST NEVER emit user content, account IDs, or tokens.

#### Scenario: Sync counter and batch rejection metrics emit exact structured JSON fields
- **WHEN** the service records an accepted sync push with `entityCount = 5`, a resolved conflict with `strategy = "lww_field_merge"`, and a rejected sync batch with `ErrorCode.CONFLICT`
- **THEN** structured JSON log events are emitted with `event_type = "metric"`, matching `metric_name` (`tempo.sync.pushes_accepted`, `tempo.sync.conflicts_resolved`, `tempo.sync.batches_rejected`), `metric_value = 1`, and respective typed fields (`entity_count = 5`, `strategy = "lww_field_merge"`, `error_code = "CONFLICT"`)

#### Scenario: Database query duration and pool snapshot metrics emit typed telemetry fields
- **WHEN** the service records a database pool snapshot and a database query duration with operation name, duration in milliseconds, and success flag
- **THEN** structured JSON log events are emitted with `event_type = "metric"`, `metric_name` (`tempo.db.pool.snapshot` and `tempo.db.query.duration_ms`), numeric `metric_value`, and the corresponding typed pool (`pool_active`, `pool_idle`, `pool_total`, `pool_waiting`) or query (`operation`, `duration_ms`, `success`) fields

#### Scenario: Unsafe or high-cardinality label inputs are sanitized before emission
- **WHEN** a caller supplies an unsafe, blank, overlong, or PII-containing label string for conflict strategy or database operation, or a negative count/duration
- **THEN** the metrics implementation replaces unsafe labels with `"unknown"`, clamps negative numeric values to `0`, and never writes raw unsafe input into JSON fields or formatted messages

### Requirement: HikariCP connection pool telemetry snapshots
The `:backend` service SHALL provide a pool metrics collector that reads active connections, idle connections, total connections, and threads awaiting connection from a HikariCP pool MXBean and records snapshots through the metrics abstraction, handling an unavailable (`null`) MXBean gracefully without throwing.

#### Scenario: Pool collector captures and emits a snapshot when MXBean is available
- **WHEN** the pool collector samples a HikariCP data source whose `hikariPoolMXBean` reports active, idle, total, and waiting thread counts
- **THEN** it returns a `DbPoolSnapshot` with matching counts and records it via `BackendMetrics.recordDbPoolSnapshot`

#### Scenario: Pool collector returns null safely when MXBean is unavailable
- **WHEN** the pool collector samples a HikariCP data source whose `hikariPoolMXBean` is `null`
- **THEN** it returns `null`, does not throw, and emits no metric event

### Requirement: Operational alerting, log retention, and incident runbook
The repository SHALL include an operational observability and alerting runbook documenting free Cloud Run HTTP metrics, exact Cloud Monitoring log-based metric definitions, anti-flap alerting policies (multi-region `GET /health/ready` uptime check, sustained 5xx ratio with a minimum request volume floor, and GCP/Neon billing alerts), 14-day Cloud Logging bucket retention aligned with `#279`, copy-pasteable Cloud Logging filter queries, and first-check/rollback triage steps.

#### Scenario: Maintainer provisions observability and triages an incident from the runbook
- **WHEN** a maintainer follows the backend observability runbook after provisioning the GCP project or during an incident
- **THEN** every log-based metric filter matches the exact JSON fields emitted by `:backend`, retention is set to 14 days within `#279`'s 7–14 day policy, alert policies avoid single-cold-start flapping, and rollback references link to `docs/operations/backend-deployment.md`
