# Backend Observability, Alerting & Incident Runbook

Operational observability, Cloud Monitoring alerting, log retention, and incident response guide for
`:backend` on **Google Cloud Run (`europe-west1`)** + **Neon Serverless Postgres (`eu-central-1`)**.
Implements [#289](https://github.com/sherrerapiqueras/Tempo-and-Habits/issues/289) (Epic #273),
honoring the privacy rules in [`privacy-and-data-protection.md`](../design/privacy-and-data-protection.md)
(#279) and the hosting/cost model in [`backend-hosting.md`](../design/backend-hosting.md) (#280).

> **Design philosophy:** Deliberately minimal — **zero Prometheus, Grafana, or OTel collector
> infrastructure** in 2.0 so Cloud Run stays scale-to-zero (`$0` at low traffic) with minimal
> solo-maintainer ops overhead. All application telemetry flows through `BackendMetrics` (swappable
> for Micrometer/Prometheus if migrating to a Hetzner VPS later).

> **Infrastructure as Code (OpenTofu):** `infra/modules/env/observability.tf` and
> `infra/modules/env/billing.tf` are the live source of truth for Cloud Logging retention/residency
> (`_Default` + `tempo-logs-eu` in `europe-west1`), the 5 bucket-scoped log-based metrics, the
> maintainer email notification channel, the parameterized multi-region uptime check, both alert
> policies, and the monthly GCP billing budget. The `gcloud` commands below remain as CLI reference.

---

## 1. Built-In Free Cloud Run HTTP Metrics

Cloud Run automatically collects and retains HTTP and container metrics in Cloud Monitoring at no
additional cost and with zero instrumentation code:

| Signal | Cloud Monitoring Metric | Useful Breakdown / Aggregation |
|:---|:---|:---|
| **Request rate** | `run.googleapis.com/request_count` | Sum per minute, grouped by `service_name` and `response_code_class` (`2xx`, `4xx`, `5xx`) |
| **Error rate (5xx ratio)** | `run.googleapis.com/request_count` | `5xx` count divided by total request count over a 5-minute rolling window |
| **Latency (p50 / p95 / p99)** | `run.googleapis.com/request_latencies` | Distribution percentiles (50th, 95th, 99th) — watch cold-start tail vs steady-state |
| **Instance scaling** | `run.googleapis.com/container/instance_count` | Split by `state` (`active` vs `idle`) to confirm scale-to-zero behavior |
| **CPU & memory pressure** | `run.googleapis.com/container/cpu/utilizations`, `memory/utilizations` | 95th/99th percentile utilization against 1 vCPU / 512 MiB container limits |

Inspect these directly in **Cloud Console → Cloud Run → `tempo-backend-prod` (or `tempo-backend-testing`) → Metrics** or build a
single Cloud Monitoring dashboard combining them with the log-based metrics below.

---

## 2. Structured JSON Metric Events & Log-Based Metrics

### 2.1 Application Metric Schema (`StructuredLogBackendMetrics`)

In `testing` and `production` (`LOG_FORMAT=JSON`), `StructuredLogBackendMetrics` logs structured JSON
events to stdout via logger `com.mandrecode.tempo.backend.metrics`. `LogFormatEncoder` enforces a
strict field allowlist (`MetricFields.ALLOWLISTED_KEYS`) so **zero** user content, account IDs, task
titles, tokens, or unlisted MDC/structured keys can ever reach Cloud Logging.

| Method (`BackendMetrics`) | `metric_name` | `metric_value` | Additional Typed JSON Fields |
|:---|:---|:---|:---|
| `recordSyncPushAccepted(entityCount)` | `tempo.sync.pushes_accepted` | `1` | `entity_count` (int `>= 0`) |
| `recordSyncConflictResolved(strategy)` | `tempo.sync.conflicts_resolved` | `1` | `strategy` (sanitized low-cardinality label) |
| `recordSyncBatchRejected(errorCode)` | `tempo.sync.batches_rejected` | `1` | `error_code` (`ErrorCode.name`) |
| `recordDbPoolSnapshot(snapshot)` | `tempo.db.pool.snapshot` | `pool_waiting` | `pool_active`, `pool_idle`, `pool_total`, `pool_waiting` (all int `>= 0`) |
| `recordDbQueryDuration(operation, durationMs, success)` | `tempo.db.query.duration_ms` | `duration_ms` | `operation` (sanitized label), `duration_ms` (long `>= 0`), `success` (boolean) |

Every metric line also includes `event_type: "metric"` and (when emitted inside an HTTP request) the
allowlisted `correlationId`.

### 2.2 Provisioning Cloud Monitoring Log-Based Metrics

Set your project once before running any commands below:

```bash
export PROJECT_ID="tempo-backend-prod"        # or tempo-backend-testing
export SERVICE_NAME="tempo-backend-prod"      # Cloud Run service name (or tempo-backend-testing)
export REGION="europe-west1"
export MAINTAINER_EMAIL="ops@tempo.mandrecode.com"
export API_HOST="api.tempo.mandrecode.com"
gcloud config set project "${PROJECT_ID}"
```

#### 1) `tempo.sync.pushes_accepted` (Delta Counter)

```bash
gcloud logging metrics create tempo.sync.pushes_accepted \
  --description="Count of accepted sync push batches" \
  --log-filter='resource.type="cloud_run_revision" AND jsonPayload.event_type="metric" AND jsonPayload.metric_name="tempo.sync.pushes_accepted"'
```

#### 2) `tempo.sync.conflicts_resolved` (Delta Counter with `strategy` label)

```bash
cat <<'EOF' > /tmp/metric-sync-conflicts-resolved.json
{
  "name": "tempo.sync.conflicts_resolved",
  "description": "Count of server-side sync conflicts resolved, labeled by strategy",
  "filter": "resource.type=\"cloud_run_revision\" AND jsonPayload.event_type=\"metric\" AND jsonPayload.metric_name=\"tempo.sync.conflicts_resolved\"",
  "metricDescriptor": {
    "metricKind": "DELTA",
    "valueType": "INT64",
    "unit": "1",
    "labels": [
      {
        "key": "strategy",
        "valueType": "STRING",
        "description": "Sanitized conflict resolution strategy"
      }
    ]
  },
  "labelExtractors": {
    "strategy": "EXTRACT(jsonPayload.strategy)"
  }
}
EOF
gcloud logging metrics create tempo.sync.conflicts_resolved \
  --config-from-file=/tmp/metric-sync-conflicts-resolved.json
```

#### 3) `tempo.sync.batches_rejected` (Delta Counter with `error_code` label)

```bash
cat <<'EOF' > /tmp/metric-sync-batches-rejected.json
{
  "name": "tempo.sync.batches_rejected",
  "description": "Count of rejected sync batches, labeled by RFC 9457 ErrorCode",
  "filter": "resource.type=\"cloud_run_revision\" AND jsonPayload.event_type=\"metric\" AND jsonPayload.metric_name=\"tempo.sync.batches_rejected\"",
  "metricDescriptor": {
    "metricKind": "DELTA",
    "valueType": "INT64",
    "unit": "1",
    "labels": [
      {
        "key": "error_code",
        "valueType": "STRING",
        "description": "Stable UPPER_SNAKE_CASE ErrorCode"
      }
    ]
  },
  "labelExtractors": {
    "error_code": "EXTRACT(jsonPayload.error_code)"
  }
}
EOF
gcloud logging metrics create tempo.sync.batches_rejected \
  --config-from-file=/tmp/metric-sync-batches-rejected.json
```

#### 4) `tempo.db.pool.waiting` (Distribution over `pool_waiting`)

```bash
cat <<'EOF' > /tmp/metric-db-pool-waiting.json
{
  "name": "tempo.db.pool.waiting",
  "description": "Distribution of threads awaiting a HikariCP database connection",
  "filter": "resource.type=\"cloud_run_revision\" AND jsonPayload.event_type=\"metric\" AND jsonPayload.metric_name=\"tempo.db.pool.snapshot\"",
  "valueExtractor": "EXTRACT(jsonPayload.pool_waiting)",
  "metricDescriptor": {
    "metricKind": "DELTA",
    "valueType": "DISTRIBUTION",
    "unit": "1"
  },
  "bucketOptions": {
    "explicitBuckets": {
      "bounds": [0, 1, 2, 5, 10, 25]
    }
  }
}
EOF
gcloud logging metrics create tempo.db.pool.waiting \
  --config-from-file=/tmp/metric-db-pool-waiting.json
```

#### 5) `tempo.db.query.duration_ms` (Distribution over `duration_ms` with `operation`, `success`)

```bash
cat <<'EOF' > /tmp/metric-db-query-duration.json
{
  "name": "tempo.db.query.duration_ms",
  "description": "Distribution of PostgreSQL query durations in milliseconds",
  "filter": "resource.type=\"cloud_run_revision\" AND jsonPayload.event_type=\"metric\" AND jsonPayload.metric_name=\"tempo.db.query.duration_ms\"",
  "valueExtractor": "EXTRACT(jsonPayload.duration_ms)",
  "metricDescriptor": {
    "metricKind": "DELTA",
    "valueType": "DISTRIBUTION",
    "unit": "ms",
    "labels": [
      {
        "key": "operation",
        "valueType": "STRING",
        "description": "Sanitized database operation label"
      },
      {
        "key": "success",
        "valueType": "STRING",
        "description": "Whether the query completed without error (true/false)"
      }
    ]
  },
  "labelExtractors": {
    "operation": "EXTRACT(jsonPayload.operation)",
    "success": "EXTRACT(jsonPayload.success)"
  },
  "bucketOptions": {
    "exponentialBuckets": {
      "numFiniteBuckets": 12,
      "growthFactor": 2,
      "scale": 5
    }
  }
}
EOF
gcloud logging metrics create tempo.db.query.duration_ms \
  --config-from-file=/tmp/metric-db-query-duration.json
```

---

## 3. Cloud Logging 14-Day Retention Policy (#279 Compliance)

[`privacy-and-data-protection.md`](../design/privacy-and-data-protection.md) commits operational
request logs to a **7–14 day rolling retention window** (with zero user content, tokens, or raw IP
addresses). Setting Cloud Logging retention to **14 days** honors that ceiling while giving a full
two weeks to investigate late user bug reports:

```bash
# Default project log bucket (Cloud Run stdout/stderr lands here by default)
gcloud logging buckets update _Default \
  --location=global \
  --retention-days=14

# Verify effective retention
gcloud logging buckets describe _Default \
  --location=global \
  --format='value(name,retentionDays,lifecycleState)'
```

> **EU regional log bucket (`europe-west1`):** Per [`backend-hosting.md`](../design/backend-hosting.md#2-eu-data-residency-check-constraint-from-279),
> when routing Cloud Run logs to a dedicated EU regional bucket (for example `tempo-logs-eu` in
> `europe-west1`), configure the exact same `--retention-days=14` on that regional bucket and route
> `_Default` sink exclusions accordingly:
>
> ```bash
> gcloud logging buckets create tempo-logs-eu \
>   --location=europe-west1 \
>   --retention-days=14
> ```

---

## 4. Anti-Flap Alerting Policies

All alerts route to a single maintainer email notification channel so a solo maintainer is notified
reliably without PagerDuty/Slack overhead or noisy single-blip false positives.

### 4.1 Create Maintainer Email Notification Channel

```bash
gcloud beta monitoring channels create \
  --display-name="Tempo Maintainer Email" \
  --type=email \
  --channel-labels="email_address=${MAINTAINER_EMAIL}"

# Capture the channel resource name for the alert policies below:
export CHANNEL_ID="$(gcloud beta monitoring channels list \
  --filter='displayName="Tempo Maintainer Email"' \
  --format='value(name)' | head -n 1)"
echo "CHANNEL_ID=${CHANNEL_ID}"
```

### 4.2 Alert 1 — Service-Down (`GET /health/ready` Multi-Region Uptime Check)

**Anti-flap design:**
- Probes `GET https://${API_HOST}/health/ready` every **60 seconds** with a **10-second timeout**
  (comfortably exceeding the ~1.5–4 s combined Cloud Run + Neon cold-start budget).
- Triggers **only when ≥ 2 probe regions fail continuously for 3 minutes (`180s`)** (at least 2–3
  consecutive failed checks across multiple regions), so a single transient cold-start hiccup or
  single-region network blip never pages.

> **Testing vs Production cadence (`#650` / `#651`):** On `testing`, OpenTofu sets
> `enable_uptime_check = false` because it is an on-demand environment: zero periodic probes run
> so both Cloud Run (`min_instance_count = 0`) and Neon Free scale to zero when idle (multi-region
> `900s` `/health/live` checks previously staggered requests every ~2–9 min and kept Cloud Run warm
> indefinitely). Production (`#651`, Neon Launch) keeps `enable_uptime_check = true` and probes
> `GET /health/ready`.

```bash
# 1) Create the HTTPS uptime check on /health/ready
gcloud monitoring uptime create tempo-backend-ready \
  --resource-type=uptime-url \
  --resource-labels="host=${API_HOST}" \
  --protocol=https \
  --path="/health/ready" \
  --period=1 \
  --timeout=10 \
  --regions=europe,usa-virginia,asia-pacific \
  --validate-ssl=true \
  --status-codes=200

export CHECK_ID="$(gcloud monitoring uptime list-configs \
  --filter='displayName="tempo-backend-ready"' \
  --format='value(name)' | awk -F/ '{print $NF}' | head -n 1)"

# 2) Create the multi-region anti-flap alert policy
cat <<EOF > /tmp/alert-service-down.json
{
  "displayName": "Tempo Backend — Service Down (/health/ready)",
  "documentation": {
    "content": "GET /health/ready failed from 2+ regions for 3 consecutive minutes. Follow docs/operations/backend-observability-runbook.md Section 6.",
    "mimeType": "text/markdown"
  },
  "combiner": "OR",
  "conditions": [
    {
      "displayName": "Uptime check failed in >= 2 regions for 3m",
      "conditionThreshold": {
        "filter": "resource.type = \"uptime_url\" AND metric.type = \"monitoring.googleapis.com/uptime_check/check_passed\" AND metric.labels.check_id = \"${CHECK_ID}\"",
        "aggregations": [
          {
            "alignmentPeriod": "60s",
            "perSeriesAligner": "ALIGN_NEXT_OLDER",
            "crossSeriesReducer": "REDUCE_COUNT_FALSE",
            "groupByFields": ["resource.label.host"]
          }
        ],
        "comparison": "COMPARISON_GT",
        "thresholdValue": 1,
        "duration": "180s",
        "trigger": {
          "count": 1
        }
      }
    }
  ],
  "alertStrategy": {
    "autoClose": "1800s"
  },
  "notificationChannels": ["${CHANNEL_ID}"]
}
EOF
gcloud monitoring policies create --policy-from-file=/tmp/alert-service-down.json
```

### 4.3 Alert 2 — Error-Rate Spike (5xx Ratio > 5% Sustained for 5m + Volume Floor)

**Anti-flap design:**
- Computes the `5xx` ratio across all requests to `${SERVICE_NAME}` over a rolling 5-minute window.
- Requires **both** `5xx ratio > 5%` **and** a **minimum request volume floor of `>= 10` requests
  in 5 minutes**, sustained for **5 minutes (`300s`)**, so a single isolated `500` during quiet
  periods never wakes the maintainer.

```bash
cat <<EOF > /tmp/alert-error-rate.json
{
  "displayName": "Tempo Backend — High 5xx Error Rate (>5% for 5m)",
  "documentation": {
    "content": "Cloud Run 5xx error ratio exceeded 5% for 5 consecutive minutes (with >=10 requests/5m). Check Cloud Logging with severity>=ERROR and follow docs/operations/backend-observability-runbook.md Section 6.",
    "mimeType": "text/markdown"
  },
  "combiner": "OR",
  "conditions": [
    {
      "displayName": "5xx ratio > 5% with >= 10 requests over 5m",
      "conditionPrometheusQueryLanguage": {
        "query": "(sum by (service_name) (rate(run_googleapis_com:request_count{monitored_resource=\"cloud_run_revision\",service_name=\"${SERVICE_NAME}\",response_code_class=\"5xx\"}[5m])) / sum by (service_name) (rate(run_googleapis_com:request_count{monitored_resource=\"cloud_run_revision\",service_name=\"${SERVICE_NAME}\"}[5m]))) > 0.05 and sum by (service_name) (increase(run_googleapis_com:request_count{monitored_resource=\"cloud_run_revision\",service_name=\"${SERVICE_NAME}\"}[5m])) >= 10",
        "duration": "300s",
        "evaluationInterval": "60s",
        "disableMetricValidation": true
      }
    }
  ],
  "alertStrategy": {
    "autoClose": "1800s"
  },
  "notificationChannels": ["${CHANNEL_ID}"]
}
EOF
gcloud monitoring policies create --policy-from-file=/tmp/alert-error-rate.json
```

### 4.4 Alert 3 — Monthly Billing Budget Alerts (`$5 / $15 / $30`)

Per [`backend-hosting.md`](../design/backend-hosting.md#8-operational--ci-implications-inputs-to-286-288-289),
configure monthly spend alerts at **$5**, **$15**, and **$30** on **both** GCP and Neon:

#### GCP Billing Budget (`$30/mo` cap alerting at ~17% `$5`, 50% `$15`, and 100% `$30`)

```bash
# Find your billing account ID
gcloud billing accounts list
export BILLING_ACCOUNT_ID="<BILLING_ACCOUNT_ID>"

gcloud billing budgets create \
  --billing-account="${BILLING_ACCOUNT_ID}" \
  --display-name="Tempo Backend Monthly Budget ($5 / $15 / $30)" \
  --budget-amount="30USD" \
  --filter-projects="projects/${PROJECT_ID}" \
  --threshold-rule=percent=0.17,basis=current-spend \
  --threshold-rule=percent=0.50,basis=current-spend \
  --threshold-rule=percent=1.00,basis=current-spend \
  --threshold-rule=percent=1.00,basis=forecasted-spend \
  --notifications-rule-monitoring-notification-channels="${CHANNEL_ID}"
```

> **Currency note:** GCP requires `currency_code` to match the billing account currency. Tempo's
> live billing account is billed in **`EUR`**, so OpenTofu (`infra/modules/env/billing.tf`)
> provisions a monthly **`30 EUR`** budget alerting at `17%` (~5 EUR), `50%` (15 EUR), and `100%`
> (30 EUR) `CURRENT_SPEND` plus `100%` `FORECASTED_SPEND`.

#### Neon Billing & Usage Alerts (`$5 / $15 / $30`)

In **Neon Console → Organization / Project → Billing → Usage & Alerts**:
1. Enable billing email notifications to `${MAINTAINER_EMAIL}`.
2. On **Neon Free Plan** (`testing`), there is no custom spend-alert UI because Free enforces hard
   `$0` caps (`1 GB` storage, `100 CU-h/mo`) and sends automatic quota emails. Custom **`$5 / $15 / $30`**
   monthly spend notifications apply upon upgrading to **Neon Launch** in `prod` (`#651`).
3. Keep Neon compute auto-suspend enabled (`5 minutes` idle) and cap max autoscaling CU (for example
   `0.25–0.5 CU` on `testing`, `0.25–1 CU` on `prod`) to prevent runaway spend from a client retry loop.

---

## 5. Copy-Pasteable Cloud Logging Filter Queries

Paste directly into **Cloud Console → Logging → Logs Explorer** (or `gcloud logging read '<filter>' --limit=50`):

### Trace a single request by `correlationId` (`X-Request-Id`)

```text
resource.type="cloud_run_revision"
jsonPayload.correlationId="<PASTE-X-REQUEST-ID>"
```

### All errors and unhandled exceptions (`severity>=ERROR`)

```text
resource.type="cloud_run_revision"
resource.labels.service_name="tempo-backend-prod"
severity>=ERROR
```

### All structured metric events (`event_type="metric"`)

```text
resource.type="cloud_run_revision"
resource.labels.service_name="tempo-backend-prod"
jsonPayload.event_type="metric"
```

### Rejected sync batches (filter by `ErrorCode`)

```text
resource.type="cloud_run_revision"
jsonPayload.event_type="metric"
jsonPayload.metric_name="tempo.sync.batches_rejected"
```

### HikariCP connection pool pressure (`pool_waiting > 0`)

```text
resource.type="cloud_run_revision"
jsonPayload.event_type="metric"
jsonPayload.metric_name="tempo.db.pool.snapshot"
jsonPayload.pool_waiting>0
```

### Slow or failed database queries (`duration_ms > 500` or `success = false`)

```text
resource.type="cloud_run_revision"
jsonPayload.event_type="metric"
jsonPayload.metric_name="tempo.db.query.duration_ms"
(jsonPayload.duration_ms>500 OR jsonPayload.success=false)
```

---

## 6. First-Checks & Incident Triage Runbook

When a service-down or error-rate alert fires, follow these checks in order (takes ~3–5 minutes):

### Step 1 — Check `/health/live` vs `/health/ready`

```bash
curl -i -sS --max-time 15 "https://${API_HOST}/health/live"
curl -i -sS --max-time 15 "https://${API_HOST}/health/ready"
```

| `/health/live` | `/health/ready` | Likely Cause | Next Action |
|:---|:---|:---|:---|
| `200 OK` | `200 OK` | Transient issue or route-specific bug | Inspect `severity>=ERROR` logs (Step 5) |
| `200 OK` | `503 SERVICE_UNAVAILABLE` | Ktor is up, but PostgreSQL (`SELECT 1`) failed or timed out (`READINESS_TIMEOUT_MS`) | Check Neon status & HikariCP pool (Steps 3–4) |
| `5xx` / timeout / connection refused | `5xx` / timeout | Cloud Run revision crash, bad startup env/config, or DNS/TLS outage | Check Cloud Run revision logs & status (Step 2) |

Note the `X-Request-Id` response header from any failing curl — paste it straight into Step 5's
`correlationId` query.

### Step 2 — Inspect Cloud Run Revision & Recent Deployments

```bash
gcloud run services describe "${SERVICE_NAME}" \
  --region="${REGION}" \
  --format='yaml(status.traffic,status.latestReadyRevisionName,status.latestCreatedRevisionName,status.conditions)'

gcloud run revisions list \
  --service="${SERVICE_NAME}" \
  --region="${REGION}" \
  --limit=5
```

- If `latestCreatedRevisionName` failed startup (for example `AppConfigException` from a missing env
  var or secret), Cloud Run keeps traffic on the previous healthy revision unless traffic was forced.
- Check startup logs with `severity>=WARNING` for the failing revision.

### Step 3 — Check Neon Console & PostgreSQL Health

1. Open **Neon Console → `tempo` project → Monitoring / Operations** and check [Neon Status](https://neonstatus.com/).
2. Verify the `production` branch compute is waking normally (not suspended due to quota/billing cap).
3. Check active connections vs Neon PgBouncer pooler limits and verify whether a recent Flyway
   migration locked a table or altered permissions for `tempo_app`.

### Step 4 — Check for HikariCP Pool Exhaustion

Run the `pool_waiting > 0` and slow-query filters from [Section 5](#5-copy-pasteable-cloud-logging-filter-queries):
- If `pool_waiting > 0` and `pool_active == pool_total`, queries are saturating `DATABASE_MAX_POOL_SIZE`
  (default `10`). Look for slow queries (`duration_ms > 500`), lock contention in Neon, or a
  client retry storm driving concurrency spikes.
- If `pool_active == 0` and `pool_total == 0` alongside `SQLState` errors in `DatabaseHealthCheck`,
  the runtime pool cannot establish connections to Neon (check credentials, TLS, or Neon outage).

### Step 5 — Correlate Errors & Confirm Blast Radius

1. Query `severity>=ERROR` in Logs Explorer and inspect `stack_trace`, `logger`, and `correlationId`.
2. Check whether errors are isolated to a single route/migration or affect all endpoints.
3. Confirm Cloud Run's **Metrics → Request count by status** to distinguish genuine `5xx` server
   faults from expected `4xx` client rejections.

### Step 6 — Rollback Quick-Reference

If the outage correlates with a recent deploy or migration, roll back immediately following the
full procedures in [`backend-deployment.md`](backend-deployment.md):

1. **Instant application rollback (zero rebuild):** Shift 100% of Cloud Run traffic back to the
   last known-good revision:
   ```bash
   gcloud run services update-traffic "${SERVICE_NAME}" \
     --region="${REGION}" \
     --to-revisions="<LAST_GOOD_REVISION>=100"
   ```
2. **Database recovery (only if a migration or bad write corrupted data):** Use Neon's 7-day PITR
   copy-on-write branch restore (`neon branches restore production --timestamp <ISO8601>`) or the
   daily encrypted GCS `pg_dump` documented in [`backend-hosting.md`](../design/backend-hosting.md#4-database-backup--restore-plan-service-side)
   and [`backend-deployment.md`](backend-deployment.md).
3. Re-verify `GET /health/live`, `GET /health/ready`, and Cloud Run `5xx` rate drop back to 0%.

---

## 7. Exit Path (Migrating Off Cloud Run)

If Tempo migrates `:backend` to a self-managed Hetzner EU VPS ([`backend-hosting.md`](../design/backend-hosting.md#7-exit-path-migrating-off-cloud-run-andor-neon)):
1. Implement `BackendMetrics` with Micrometer + Prometheus registry (exposing `/metrics` on a
   private/loopback port) and swap the single `AppDependencies.metrics` wiring.
2. Point an external uptime monitor (e.g., UptimeRobot/Healthchecks.io) at `GET /health/ready` and
   keep the exact same `LogFormatEncoder` JSON output for local `journald`/Docker log rotation with
   14-day retention.

---

## 8. Live Verification Record (`testing`, 2026-12-29)

Live provisioning for `tempo-backend-testing` completed via OpenTofu (`#650`, Epic `#648`):

- **OpenTofu CI apply & drift check:** `apply-testing` run [`52523224762`](https://github.com/sherrerapiqueras/tempo/actions/runs/52523224762) applied all 21/21 resources cleanly; subsequent read-only `plan-testing` run [`52523713972`](https://github.com/sherrerapiqueras/tempo/actions/runs/52523713972) reported `No changes. Your infrastructure matches the configuration.` (0 drift).
- **14-day EU log retention & routing (`#279`):** Verified `retentionDays = 14` (`ACTIVE`) on both `_Default` (`global`) and `tempo-logs-eu` (`europe-west1`). Live `GET /health/live` (`200 OK`) landed directly in `tempo-logs-eu` with `exclude-cloud-run-from-default` active on `_Default`.
- **5 bucket-scoped log-based metrics:** Verified active on `projects/tempo-backend-testing/locations/europe-west1/buckets/tempo-logs-eu`: `tempo.sync.pushes_accepted`, `tempo.sync.conflicts_resolved`, `tempo.sync.batches_rejected` (`INT64`), `tempo.db.pool.waiting`, and `tempo.db.query.duration_ms` (`DISTRIBUTION`).
- **Uptime check & alert policies:** Initially verified `tempo-backend-testing-health` (`GET /health/live`, `900s`) reporting `check_passed = True`, and both managed alert policies active (`Service Down (/health/live)` `CRITICAL`, `High 5xx Error Rate (>5% for 5m)` `ERROR`). **Subsequent update:** `testing` uptime probing was disabled (`enable_uptime_check = false`) so Cloud Run and Neon Free scale to zero between on-demand sessions; the maintainer email channel, `High 5xx Error Rate (>5% for 5m)` PromQL alert, EU logging, 5 log-based metrics, and monthly billing budget remain active.
- **Monthly GCP billing budget:** Verified `Tempo Backend (testing) Monthly Budget (30 EUR)` scoped to `projects/331394853106` with `0.17 / 0.5 / 1.0` `CURRENT_SPEND` and `1.0` `FORECASTED_SPEND` thresholds.
- **End-to-end email alert delivery:** Verified using a temporary metric-threshold smoke policy (`run.googleapis.com/request_count > 0`) on the `Tempo Maintainer Email (testing)` channel. Incident `projects/tempo-backend-testing/alerts/0.ogs0iw6g51x6` opened at `2026-12-29T12:57:53Z`, email delivery was confirmed by the maintainer, and the temporary policy was immediately deleted (leaving only the 2 OpenTofu-managed policies).
- **Neon alerts:** Confirmed `tempo-testing` is on the Neon **Free Plan** (`$0/mo` hard caps: `1 GB` storage, `100 CU-h/mo`, automatic quota emails); custom `$5 / $15 / $30` Neon spend alerts are deferred to **Neon Launch** in `prod` (`#651`).
