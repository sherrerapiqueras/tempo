# Design

## Context

Issue `#289` completes the backend observability and alerting story for Epic `#273` on top of `#287`'s structured logging and health probes (`LogFormatEncoder`, `CorrelationId`, `GET /health/live`, `GET /health/ready`) and `#286`'s HikariCP + PostgreSQL persistence layer.

Key constraints from `#279` (privacy), `#280` (hosting), and `#287` (service baseline):
- Cloud Run (`europe-west1`) scales to zero, so a persistent Prometheus scraper or Grafana/OTel collector stack would defeat `$0` idle hosting and add solo-maintainer ops burden.
- Cloud Logging already ingests stdout JSON lines from Cloud Run for free within generous quotas, and Cloud Monitoring supports log-based counter/distribution metrics directly over `jsonPayload` fields.
- Privacy guardrails (`docs/design/privacy-and-data-protection.md`) prohibit logging user content, account IDs, tokens, or raw IP addresses, and cap operational log retention at 7–14 days.
- `:backend` must remain pure JVM (JDK 25), zero Android dependencies, zero detekt baseline, and ≥ 80% line / ≥ 70% branch Kover coverage.

## Goals / Non-Goals

**Goals:**
- Provide a clean, swappable `BackendMetrics` interface under `com.mandrecode.tempo.backend.core.observability` so future exit to a Hetzner VPS can swap in a Micrometer/Prometheus implementation without changing feature code.
- Emit Cloud Logging-compatible structured JSON metric events (`event_type = "metric"`) via SLF4J + `net.logstash.logback.argument.StructuredArguments.kv(...)` with native JSON numbers and booleans, zero thread-local MDC mutation, and coroutine safety.
- Enforce a strict field allowlist in `LogFormatEncoder` (`AllowlistedArgumentsJsonProvider` using `SingleFieldAppendingMarker.fieldName`) so only declared metric fields are serialized into JSON output and arbitrary/PII arguments or MDC keys can never leak.
- Provide `DbPoolSnapshot` and `HikariPoolMetricsCollector` to sample `HikariPoolMXBean` safely (including `null` MXBean handling) and wire `metrics: BackendMetrics` into `AppDependencies`.
- Deliver a concise, copy-pasteable operational runbook (`docs/operations/backend-observability-runbook.md`) covering Cloud Run's built-in HTTP metrics, log-based metrics, anti-flap alerts, 14-day Cloud Logging retention, Log Explorer queries, and incident triage / rollback references.

**Non-Goals:**
- Deploying Prometheus, Grafana, Micrometer, or OpenTelemetry exporters in 2.0.
- Creating a background polling scheduler inside the Ktor process that would keep Cloud Run instances or Neon compute awake when idle.
- Executing live `gcloud` provisioning commands before the GCP project is created (tracked as unchecked tasks in `tasks.md`).
- Touching `#288`-owned container/deployment files.

## Decisions

### 1. Structured Arguments with Strict Allowlist over MDC
- **Decision:** Emit metric fields via `StructuredArguments.kv(key, value)` attached to SLF4J log events and add an internal `AllowlistedArgumentsJsonProvider` (`AbstractJsonProvider<ILoggingEvent>`) to `LogFormatEncoder`'s JSON composite encoder.
- **Why:**
  1. `logstash-logback-encoder` 9.0 is already a `:backend` dependency (no new library).
  2. Unlike MDC (which stores `Map<String, String>` in thread-local storage), `StructuredArguments.kv` is per-event (100% coroutine-safe without MDC cleanup leaks) and emits **native JSON numbers and booleans** (`"duration_ms": 42`, `"success": true`, `"pool_waiting": 0`), which Cloud Monitoring `EXTRACT(...)` and log filters consume cleanly.
  3. Built-in `ArgumentsJsonProvider` serializes *every* structured argument unconditionally, which risks accidental PII leakage if future code passes an unreviewed `kv(...)`. Subclassing `AbstractJsonProvider<ILoggingEvent>` and filtering `SingleFieldAppendingMarker` instances against `MetricFields.ALLOWLISTED_KEYS` guarantees defense-in-depth while keeping `MdcJsonProvider` locked strictly to `CorrelationId.MDC_KEY`.
- **Allowlisted keys:** `event_type`, `metric_name`, `metric_value`, `entity_count`, `strategy`, `error_code`, `operation`, `duration_ms`, `success`, `pool_active`, `pool_idle`, `pool_total`, `pool_waiting`.

### 2. Metric Event Schema & Label Sanitization
Every metric event emitted by `StructuredLogBackendMetrics` logs at `INFO` to dedicated logger `com.mandrecode.tempo.backend.metrics` with:

| Method | `metric_name` | `metric_value` | Additional typed fields |
|:---|:---|:---|:---|
| `recordSyncPushAccepted(entityCount)` | `tempo.sync.pushes_accepted` | `1` | `entity_count: Int` (`>= 0`) |
| `recordSyncConflictResolved(strategy)` | `tempo.sync.conflicts_resolved` | `1` | `strategy: String` (sanitized label) |
| `recordSyncBatchRejected(errorCode)` | `tempo.sync.batches_rejected` | `1` | `error_code: String` (`errorCode.name`) |
| `recordDbPoolSnapshot(snapshot)` | `tempo.db.pool.snapshot` | `snapshot.threadsAwaitingConnection` | `pool_active`, `pool_idle`, `pool_total`, `pool_waiting` |
| `recordDbQueryDuration(operation, durationMs, success)` | `tempo.db.query.duration_ms` | `durationMs` (`>= 0`) | `operation: String` (sanitized label), `duration_ms: Long`, `success: Boolean` |

- **Low-cardinality label sanitizer (`MetricLabels.sanitize`):** Trims and lowercases `strategy` and `operation`; accepts only `^[a-z0-9._-]+$` up to 64 characters, and rejects UUIDs / email-like or whitespace-containing strings by replacing any non-matching or blank value with `"unknown"`. This prevents user content, account UUIDs, or high-cardinality strings from ever entering JSON fields or formatted messages.
- **Non-negative numeric clamping:** Negative counts or durations are clamped to `0` rather than throwing inside live request handlers.

### 3. `DbPoolSnapshot` & `HikariPoolMetricsCollector`
- `DbPoolSnapshot` is a pure Kotlin data class holding `activeConnections: Int`, `idleConnections: Int`, `totalConnections: Int`, and `threadsAwaitingConnection: Int` (validated non-negative or clamped cleanly; using `init { require(...) }` ensures direct construction catches bugs in tests while `HikariPoolMetricsCollector` clamps MXBean readings with `coerceAtLeast(0)`).
- `HikariPoolMetricsCollector(mxBeanProvider: () -> HikariPoolMXBean?, metrics: BackendMetrics)` (with a convenience constructor accepting `HikariDataSource` and `BackendMetrics`) provides:
  - `captureSnapshot(): DbPoolSnapshot?` — reads the MXBean once and returns `null` if unavailable.
  - `collectAndRecord(): DbPoolSnapshot?` — captures a snapshot and invokes `metrics.recordDbPoolSnapshot(snapshot)` only when non-null.
- Accepting a `() -> HikariPoolMXBean?` lambda (with a secondary constructor for `HikariDataSource`) makes unit testing clean with MockK without needing a live JDBC driver or open pool.

### 4. Wiring in `AppDependencies`
- Add `val metrics: BackendMetrics = StructuredLogBackendMetrics()` to `AppDependencies` (and pass it through `AppDependencies.default(...)` and `AppDependencies.withDatabase(...)` with default `StructuredLogBackendMetrics()`), preserving source compatibility for all existing callers and tests.
- Provide `NoOpBackendMetrics` (or keep `StructuredLogBackendMetrics` default + allow fake/MockK `BackendMetrics` in tests) — wait: let's keep the surface minimal (just `BackendMetrics` interface and `StructuredLogBackendMetrics`, and `NoOpBackendMetrics` only if needed; actually no dead code means higher Kover coverage and cleaner API!).

### 5. Cloud Monitoring Log-Based Metrics, Anti-Flap Alerts & 14-Day Retention
- Cloud Run provides free built-in HTTP request count, status class, and latency percentiles (`run.googleapis.com/request_count`, `run.googleapis.com/request_latencies`).
- Log-based metrics in Cloud Monitoring extract from `jsonPayload.event_type="metric"`:
  - `tempo_sync_pushes_accepted` (delta counter, filter `jsonPayload.metric_name="tempo.sync.pushes_accepted"`)
  - `tempo_sync_conflicts_resolved` (delta counter, filter `jsonPayload.metric_name="tempo.sync.conflicts_resolved"`, label `strategy`)
  - `tempo_sync_batches_rejected` (delta counter, filter `jsonPayload.metric_name="tempo.sync.batches_rejected"`, label `error_code`)
  - `tempo_db_pool_waiting` (distribution, filter `jsonPayload.metric_name="tempo.db.pool.snapshot"`, extractor `EXTRACT(jsonPayload.pool_waiting)`)
  - `tempo_db_query_duration_ms` (distribution, filter `jsonPayload.metric_name="tempo.db.query.duration_ms"`, extractor `EXTRACT(jsonPayload.duration_ms)`, labels `operation`, `success`)
- Note: Document both the logical metric names (`tempo.sync.pushes_accepted`, etc.) emitted in `metric_name` and the Cloud Monitoring log-based metric resource IDs cleanly so filters and commands work verbatim in `gcloud`.
- Retention: `gcloud logging buckets update _Default --location=global --retention-days=14` (plus EU regional bucket note aligned with `#280`/`#279` 7–14 day commitment).
- Anti-flap alerting:
  1. Uptime check on `GET /health/ready` every 1 min with 10s timeout (accommodating 1.5–4s cold start) alerting only when **≥ 2 regions fail for 3–5 consecutive minutes**.
  2. Error-rate spike alerting only when 5xx ratio `> 5%` sustained for **5 minutes** AND minimum request count floor (`>= 10` requests / 5m) is met.
  3. Billing budget alerts at `$5 / $15 / $30` on both GCP Billing and Neon Console.

## Risks / Trade-offs

- **Log-based metric cardinality:** If future feature code passes dynamic IDs into `strategy` or `operation`, Cloud Monitoring label cardinality could spike. *Mitigation:* `MetricLabels.sanitize` enforces lowercase `[a-z0-9._-]+`, max length 64, and explicitly rejects UUID patterns (`[0-9a-f]{8}-...`) so accidental UUIDs collapse to `"unknown"`.
- **Log volume cost on Cloud Logging:** Emitting one INFO log line per metric event adds small log volume. *Mitigation:* At 2.0 scale (~30k–300k requests/month, well under Cloud Logging's 50 GiB/month free tier), structured JSON lines (~250 bytes each) consume < 100 MiB/month ($0). If traffic grows toward 1,000+ always-active users, swap `BackendMetrics` to Micrometer/Prometheus on VPS.
- **Unprovisioned GCP project:** Live Cloud Monitoring policies, uptime checks, and log retention cannot be applied until GCP infrastructure is created. *Mitigation:* Keep this OpenSpec change active with Section 5 tasks unchecked until the maintainer runs the documented `gcloud` commands.
