## 1. Metrics Abstraction & Structured Logging

- [x] 1.1 Create `BackendMetrics`, `MetricNames`, `MetricFields`, and `MetricLabels` under `backend/src/main/kotlin/com/mandrecode/tempo/backend/core/observability/`
- [x] 1.2 Implement `StructuredLogBackendMetrics` emitting privacy-safe structured JSON metric events via SLF4J + `StructuredArguments.kv(...)` with low-cardinality label sanitization and non-negative numeric clamping
- [x] 1.3 Create `DbPoolSnapshot` and `HikariPoolMetricsCollector` reading HikariCP `HikariPoolMXBean` (`active`, `idle`, `total`, `threadsAwaitingConnection`) with safe `null` MXBean handling
- [x] 1.4 Update `LogFormatEncoder` JSON mode with an allowlisted structured-argument provider covering metric fields (`event_type`, `metric_name`, `metric_value`, `entity_count`, `strategy`, `error_code`, `operation`, `duration_ms`, `success`, `pool_active`, `pool_idle`, `pool_total`, `pool_waiting`) while continuing to drop unlisted MDC keys and unlisted structured arguments
- [x] 1.5 Wire `metrics: BackendMetrics` into `AppDependencies` (defaulting to `StructuredLogBackendMetrics()`) without breaking existing callers

## 2. Unit Tests & Coverage Verification

- [x] 2.1 Add unit tests for `StructuredLogBackendMetrics` using Logback `ListAppender` + `LogFormatEncoder` verifying exact JSON output fields and native JSON types for all 5 metric methods
- [x] 2.2 Add privacy and allowlist unit tests confirming unlisted MDC keys, unlisted structured arguments, PII/user-content strings, UUID-like high-cardinality labels, and negative numeric inputs are sanitized or dropped
- [x] 2.3 Add unit tests for `DbPoolSnapshot`, `HikariPoolMetricsCollector` (mocked `HikariPoolMXBean`, `HikariDataSource`, and `null` MXBean edge case), and `AppDependencies` default metrics wiring

## 3. Operational Runbook & Documentation

- [x] 3.1 Create `docs/operations/backend-observability-runbook.md` covering free Cloud Run HTTP metrics, exact `gcloud` commands / JSON specs for all 5 Cloud Monitoring log-based metrics, anti-flap alerting policies (multi-region `/health/ready` uptime check, sustained 5xx ratio with volume floor, GCP & Neon `$5 / $15 / $30` billing alerts), 14-day Cloud Logging retention (`#279`), copy-pasteable Cloud Logging filter queries, first-check triage steps, and rollback quick-reference linking to `docs/operations/backend-deployment.md`
- [x] 3.2 Update `docs/agents/BACKEND.md` and `docs/README.md` to reference the new metrics abstraction, allowlisted JSON metric fields, and `docs/operations/backend-observability-runbook.md`

## 4. Local Validation & Quality Gates

- [x] 4.1 Run `./gradlew ktlintFormat`, `./gradlew :backend:ktlintCheck`, `./gradlew :backend:detekt`, `:backend:compileKotlin`, `:backend:compileTestKotlin`, and all non-Docker `:backend` unit tests
- [x] 4.2 Run `openspec validate feat-289-backend-observability-alerting --strict` and verify zero errors or warnings

## 5. Live Cloud Provisioning (Verified on `testing` in `#650`; `prod` tracked in `#651`)

- [x] 5.1 Configure 14-day Cloud Logging retention (`_Default` and EU regional bucket `tempo-logs-eu` in `europe-west1`) via OpenTofu on `testing` (`prod` deferred to `#651`)
- [x] 5.2 Provision the 5 Cloud Monitoring log-based metrics (`tempo.sync.pushes_accepted`, `tempo.sync.conflicts_resolved`, `tempo.sync.batches_rejected`, `tempo.db.pool.waiting`, `tempo.db.query.duration_ms`) scoped to `tempo-logs-eu` via OpenTofu
- [x] 5.3 Provision the maintainer email notification channel, multi-region uptime check & service-down alert (`GET /health/live` every `900s` on `testing`; `/health/ready` on `prod` in `#651`), 5xx error-rate spike alert (with volume floor), and GCP `30 EUR` monthly budget (Neon Free uses hard `$0` caps; Launch alerts deferred to `#651`), and verify live email alert delivery on `testing`
