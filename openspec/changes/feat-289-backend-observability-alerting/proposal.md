# Proposal

## Why

GitHub issue [#289](https://github.com/sherrerapiqueras/Tempo-and-Habits/issues/289) (`infra: backend observability and alerting`, part of Epic #273) closes the operational visibility gap for `:backend` before staging and production deployments go live. Without a privacy-safe metrics abstraction, database pool telemetry, log retention enforcement, alerting policies, and an incident runbook, a solo maintainer cannot detect service outages, error-rate spikes, database pool exhaustion, or sync regressions without introducing a heavy Prometheus/Grafana stack that conflicts with Cloud Run's scale-to-zero cost model.

## What Changes

- Introduce a swappable `BackendMetrics` interface and `StructuredLogBackendMetrics` implementation under `backend/src/main/kotlin/com/mandrecode/tempo/backend/core/observability/` that emits Cloud Logging-compatible structured JSON metric events (`event_type = "metric"`) for sync counters (`tempo.sync.pushes_accepted`, `tempo.sync.conflicts_resolved`, `tempo.sync.batches_rejected`) and database telemetry (`tempo.db.pool.snapshot`, `tempo.db.query.duration_ms`) with strict low-cardinality label sanitization and zero PII/user-content leakage.
- Add `DbPoolSnapshot` and `HikariPoolMetricsCollector` to safely sample HikariCP `HikariPoolMXBean` metrics (`active`, `idle`, `total`, `threadsAwaitingConnection`) including null MXBean handling, and wire `BackendMetrics` into `AppDependencies` (defaulting to `StructuredLogBackendMetrics()`).
- Extend `LogFormatEncoder` JSON output with an explicit allowlist of structured metric argument keys (`event_type`, `metric_name`, `metric_value`, `entity_count`, `strategy`, `error_code`, `operation`, `duration_ms`, `success`, `pool_active`, `pool_idle`, `pool_total`, `pool_waiting`) while continuing to block arbitrary or sensitive MDC keys and unlisted structured arguments.
- Add comprehensive unit tests covering structured JSON metric emission, PII/allowlist isolation, low-cardinality label sanitization, and HikariCP MXBean sampling while preserving `:backend` Kover coverage thresholds (≥ 80% line / ≥ 70% branch) and zero detekt baseline.
- Add an operational observability, alerting, and incident response runbook (`docs/operations/backend-observability-runbook.md`) documenting free Cloud Run HTTP metrics, exact `gcloud` commands and policy specs for log-based metrics, anti-flap alerting policies (uptime check on `GET /health/ready`, error-rate spike with minimum volume floor, GCP/Neon billing alerts), 14-day Cloud Logging retention honoring `#279`, copy-pasteable Cloud Logging filter queries, and first-check/rollback triage steps; cross-link from `docs/agents/BACKEND.md` and `docs/README.md`.

### Non-Goals

- No self-hosted Prometheus, Grafana, OpenTelemetry collector, or paid APM stack in 2.0 (the `BackendMetrics` interface keeps a clean exit path to Micrometer/Prometheus if migrating to a VPS later).
- No live GCP project provisioning in this change (the live Cloud Monitoring, uptime check, notification channel, and log-retention provisioning steps remain explicitly unchecked in `tasks.md` until the GCP project is provisioned).
- No changes to deployment infrastructure (`Dockerfile`, `.github/workflows/deploy-backend.yml`, `MigrateMain.kt`, `scripts/ci/*`, `release-please-config.json`), owned by `#288`.

## Capabilities

### New Capabilities

<!-- None: extends the existing backend-observability capability. -->

### Modified Capabilities

- `backend-observability`: Add structured JSON metric event emission via a swappable `BackendMetrics` abstraction, allowlisted metric argument serialization in `LogFormatEncoder`, HikariCP pool snapshot collection, and documented Cloud Monitoring alerting, 14-day log retention, and incident triage runbook contracts.

## Impact

- **Backend runtime (`:backend`)**: New classes in `com.mandrecode.tempo.backend.core.observability`, updated `LogFormatEncoder.kt`, and `metrics: BackendMetrics` property wired into `AppDependencies.kt`. Zero new Gradle dependencies (reuses existing `logstash-logback-encoder`, `hikaricp`, and `slf4j`).
- **Backend tests (`:backend`)**: New unit tests under `backend/src/test/kotlin/com/mandrecode/tempo/backend/core/observability/`.
- **Documentation (`docs/`)**: New `docs/operations/backend-observability-runbook.md`, plus index/reference updates in `docs/agents/BACKEND.md` and `docs/README.md`.
- **Android (`:app`)**: Zero impact; strict module isolation maintained.
