## MODIFIED Requirements

### Requirement: Structured JSON and pretty logging with privacy guardrails
The `:backend` service SHALL emit Cloud Logging-friendly JSON (`timestamp`, `severity`, `message`, `logger`, `correlationId`, and `stack_trace`) when `LOG_FORMAT=JSON` and human-readable console logs when `LOG_FORMAT=PRETTY`. JSON output MUST restrict structured arguments to an explicit metric field allowlist and MUST drop unlisted MDC keys, unlisted structured arguments, query strings, bodies, credentials, tokens, and user content.

#### Scenario: HTTP call log omits query strings and sensitive data
- **WHEN** a client sends a request to `/health/live?token=secret-token&invite=abc`
- **THEN** the call log records the HTTP method, path `/health/live`, status code, duration, and correlation ID, and omits `token=secret-token` and `invite=abc`

#### Scenario: JSON encoder serializes only allowlisted metric fields and correlationId
- **WHEN** a log event carries allowlisted metric structured arguments, `correlationId` in MDC, an unlisted MDC key, and an unlisted structured argument
- **THEN** the encoded JSON contains `correlationId` and the allowlisted metric fields with native JSON types and omits both the unlisted MDC key and the unlisted structured argument

## ADDED Requirements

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
