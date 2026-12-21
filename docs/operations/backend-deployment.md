# Backend Deployment & Operations Runbook

Operational guide for packaging, bootstrapping, migrating, deploying, measuring, and rolling back the
`:backend` Ktor service (#288, architecture locked in [`docs/design/backend-hosting.md`](../design/backend-hosting.md)).

---

## 1. Architecture & EU Data Residency Summary

| Component | Provider & Region | Purpose |
|:---|:---|:---|
| **Runtime compute** | Google Cloud Run — `europe-west1` (Belgium, Tier 1) | Runs `tempo-backend-staging` / `tempo-backend-prod` (scale-to-zero, `--cpu-boost`, non-root `tempo` user, port `8080`). |
| **Migration runner** | Google Cloud Run Job — `europe-west1` (Belgium) | Runs `MigrateMainKt` from the exact same immutable image before every revision deploy. |
| **Container registry** | Google Artifact Registry — `europe-west1` (Belgium) | Stores immutable `sha-<short>` and floating `staging` OCI images. |
| **Secrets store** | Google Cloud Secret Manager — `europe-west1` (user-managed EU replication) | Holds `DATABASE_URL_*` (restricted pooled `tempo_app`) and `DATABASE_MIGRATION_URL_*` (direct unpooled `tempo_migrator`). |
| **PostgreSQL datastore** | Neon Serverless Postgres — `eu-central-1` (Frankfurt) | Pooled endpoint (`-pooler.`) for runtime queries; direct unpooled endpoint for Flyway migrations. |
| **Off-vendor DB backups** | EU GCS bucket — `europe-west1` | Daily encrypted `pg_dump --format=custom` with 7-day auto-expiry lifecycle (production). |

All compute, secrets, container images, database storage, WAL history, and off-vendor backups remain strictly inside EU regions per [`docs/design/privacy-and-data-protection.md`](../design/privacy-and-data-protection.md).

---

## 2. Local Container Build & Smoke Test

Build the layered multi-stage image from the **repository root** (root `.dockerignore` excludes `:app`, `:benchmark`, docs, and local artifacts):

```bash
docker build -f backend/Dockerfile -t tempo-backend:local .
```

Verify the non-root user and pre-deploy migration fail-fast behavior:

```bash
# Should print: tempo
docker run --rm --entrypoint id tempo-backend:local -un

# Should exit non-zero without leaking secrets when DATABASE_MIGRATION_URL is unset
docker run --rm -e TEMPO_ENV=staging tempo-backend:local com.mandrecode.tempo.backend.core.db.MigrateMainKt
```

Run migrations against the local Compose PostgreSQL 17 instance (`docker compose up -d`):

```bash
docker run --rm --network host \
  -e TEMPO_ENV=development \
  -e DATABASE_MIGRATION_URL="jdbc:postgresql://localhost:5432/tempo" \
  -e DATABASE_MIGRATION_USER="tempo_migrator" \
  -e DATABASE_MIGRATION_PASSWORD="tempo_migrator_dev" \
  tempo-backend:local com.mandrecode.tempo.backend.core.db.MigrateMainKt
```

Start the Ktor runtime server container locally:

```bash
docker run --rm --network host \
  -e TEMPO_ENV=development \
  -e PORT=8080 \
  -e DATABASE_URL="jdbc:postgresql://localhost:5432/tempo" \
  tempo-backend:local
```

---

## 3. Staging Bootstrap Guide (GCP `europe-west1` + Neon `eu-central-1`)

Run this one-time setup when provisioning the live staging environment.

### 3.1 Provision Neon Staging Database & Least-Privilege Roles (`eu-central-1`)

1. Create a Neon project in **AWS Europe (Frankfurt) — `eu-central-1`** (Neon Free tier for staging) with database `tempo` and branch `staging` (or a dedicated staging Neon project so staging is completely isolated from production).
2. Connect as the Neon project owner via `psql` over the **direct (unpooled)** host and create the two separated roles matching `docker/postgres/init/01-init-roles.sql`:

```sql
-- 1. Privileged schema owner used ONLY by pre-deploy Flyway migrations (direct connection).
CREATE ROLE tempo_migrator LOGIN PASSWORD '<STRONG_MIGRATOR_PASSWORD>';
GRANT CREATE, USAGE ON SCHEMA public TO tempo_migrator;
GRANT CONNECT ON DATABASE tempo TO tempo_migrator;

-- 2. Restricted runtime role (NOBYPASSRLS) used ONLY by Cloud Run Ktor service (pooled connection).
CREATE ROLE tempo_app
    LOGIN
    NOSUPERUSER
    NOCREATEDB
    NOCREATEROLE
    NOINHERIT
    NOREPLICATION
    NOBYPASSRLS
    PASSWORD '<STRONG_APP_PASSWORD>';

REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT CONNECT ON DATABASE tempo TO tempo_app;
GRANT USAGE ON SCHEMA public TO tempo_app;
```

3. Record the two JDBC connection strings (both requiring TLS `sslmode=require`):
   - **Direct unpooled URL** (for `DATABASE_MIGRATION_URL_STAGING` — host does **NOT** contain `-pooler.`):
     `jdbc:postgresql://tempo_migrator:<STRONG_MIGRATOR_PASSWORD>@<ep-direct-host>.eu-central-1.aws.neon.tech/tempo?sslmode=require`
   - **PgBouncer pooled URL** (for `DATABASE_URL_STAGING` — host **DOES** contain `-pooler.`):
     `jdbc:postgresql://tempo_app:<STRONG_APP_PASSWORD>@<ep-direct-host>-pooler.eu-central-1.aws.neon.tech/tempo?sslmode=require`

> **Invariant:** `tempo_app` never owns tables, cannot execute DDL, has `NOBYPASSRLS`, and has zero access to `flyway_schema_history`. Table-level `SELECT, INSERT, UPDATE, DELETE` grants are applied explicitly by Flyway migrations (`V1__create_accounts_and_devices.sql` and subsequent migrations).

### 3.2 Provision GCP Project, Artifact Registry, Secret Manager & IAM (`europe-west1`)

Set shell variables first:

```bash
export GCP_PROJECT_ID="<your-gcp-project-id>"
export GCP_PROJECT_NUMBER="$(gcloud projects describe "$GCP_PROJECT_ID" --format='value(projectNumber)')"
export GCP_REGION="europe-west1"
export AR_REPO="tempo-backend"
export GITHUB_REPO="sherrerapiqueras/tempo"
```

1. **Enable required Google Cloud APIs:**

```bash
gcloud services enable \
  run.googleapis.com \
  artifactregistry.googleapis.com \
  secretmanager.googleapis.com \
  iam.googleapis.com \
  iamcredentials.googleapis.com \
  --project "$GCP_PROJECT_ID"
```

2. **Create the EU Artifact Registry repository and retention policy** (keeps stored images within the 0.5 GB Always Free allowance):

```bash
gcloud artifacts repositories create "$AR_REPO" \
  --project "$GCP_PROJECT_ID" \
  --location "$GCP_REGION" \
  --repository-format docker \
  --description "Tempo backend OCI container images"

cat <<'EOF' > /tmp/ar-cleanup-policy.json
[
  {
    "name": "keep-recent-images",
    "action": { "type": "Keep" },
    "mostRecentVersions": { "keepCount": 5 }
  },
  {
    "name": "delete-old-untagged",
    "action": { "type": "Delete" },
    "condition": { "olderThan": "7d" }
  }
]
EOF

gcloud artifacts repositories set-cleanup-policies "$AR_REPO" \
  --project "$GCP_PROJECT_ID" \
  --location "$GCP_REGION" \
  --policy /tmp/ar-cleanup-policy.json
rm -f /tmp/ar-cleanup-policy.json
```

3. **Create three least-privilege Service Accounts** (strictly separating CI deploy, migration execution, and runtime serving):

```bash
# Runtime Cloud Run service identity (reads ONLY pooled DATABASE_URL_STAGING)
gcloud iam service-accounts create tempo-backend-staging-runtime \
  --project "$GCP_PROJECT_ID" \
  --display-name "Tempo Backend Staging Runtime"

# Pre-deploy Cloud Run Job identity (reads ONLY direct DATABASE_MIGRATION_URL_STAGING)
gcloud iam service-accounts create tempo-backend-staging-migrator \
  --project "$GCP_PROJECT_ID" \
  --display-name "Tempo Backend Staging Migrator"

# GitHub Actions keyless OIDC deploy identity (pushes images, runs migration job, deploys Cloud Run)
gcloud iam service-accounts create github-deploy \
  --project "$GCP_PROJECT_ID" \
  --display-name "GitHub Actions Backend Deployer"
```

4. **Store staging database URLs in EU-pinned Secret Manager** and bind per-secret IAM:

```bash
# Create EU-only secrets (user-managed replication strictly inside europe-west1)
gcloud secrets create DATABASE_URL_STAGING \
  --project "$GCP_PROJECT_ID" \
  --replication-policy user-managed \
  --locations "$GCP_REGION"

gcloud secrets create DATABASE_MIGRATION_URL_STAGING \
  --project "$GCP_PROJECT_ID" \
  --replication-policy user-managed \
  --locations "$GCP_REGION"

# Populate secret values without leaving them in shell history
printf '%s' "<POOLED_TEMPO_APP_JDBC_URL>" | \
  gcloud secrets versions add DATABASE_URL_STAGING --project "$GCP_PROJECT_ID" --data-file=-

printf '%s' "<DIRECT_TEMPO_MIGRATOR_JDBC_URL>" | \
  gcloud secrets versions add DATABASE_MIGRATION_URL_STAGING --project "$GCP_PROJECT_ID" --data-file=-

# Runtime SA can ONLY access DATABASE_URL_STAGING (never DATABASE_MIGRATION_URL_STAGING)
gcloud secrets add-iam-policy-binding DATABASE_URL_STAGING \
  --project "$GCP_PROJECT_ID" \
  --member "serviceAccount:tempo-backend-staging-runtime@${GCP_PROJECT_ID}.iam.gserviceaccount.com" \
  --role "roles/secretmanager.secretAccessor"

# Migrator SA can ONLY access DATABASE_MIGRATION_URL_STAGING
gcloud secrets add-iam-policy-binding DATABASE_MIGRATION_URL_STAGING \
  --project "$GCP_PROJECT_ID" \
  --member "serviceAccount:tempo-backend-staging-migrator@${GCP_PROJECT_ID}.iam.gserviceaccount.com" \
  --role "roles/secretmanager.secretAccessor"
```

5. **Grant least-privilege IAM roles to `github-deploy`:**

```bash
export DEPLOY_SA="github-deploy@${GCP_PROJECT_ID}.iam.gserviceaccount.com"

# Push images to Artifact Registry
gcloud artifacts repositories add-iam-policy-binding "$AR_REPO" \
  --project "$GCP_PROJECT_ID" \
  --location "$GCP_REGION" \
  --member "serviceAccount:${DEPLOY_SA}" \
  --role "roles/artifactregistry.writer"

# Deploy Cloud Run services and jobs
gcloud projects add-iam-policy-binding "$GCP_PROJECT_ID" \
  --member "serviceAccount:${DEPLOY_SA}" \
  --role "roles/run.developer"

# Allow github-deploy to attach runtime/migrator service accounts to Cloud Run service/job
gcloud iam service-accounts add-iam-policy-binding \
  "tempo-backend-staging-runtime@${GCP_PROJECT_ID}.iam.gserviceaccount.com" \
  --project "$GCP_PROJECT_ID" \
  --member "serviceAccount:${DEPLOY_SA}" \
  --role "roles/iam.serviceAccountUser"

gcloud iam service-accounts add-iam-policy-binding \
  "tempo-backend-staging-migrator@${GCP_PROJECT_ID}.iam.gserviceaccount.com" \
  --project "$GCP_PROJECT_ID" \
  --member "serviceAccount:${DEPLOY_SA}" \
  --role "roles/iam.serviceAccountUser"
```

6. **Configure Keyless GitHub Actions Workload Identity Federation (WIF — zero static JSON keys):**

```bash
gcloud iam workload-identity-pools create "github-pool" \
  --project "$GCP_PROJECT_ID" \
  --location "global" \
  --display-name "GitHub Actions Pool"

gcloud iam workload-identity-pools providers create-oidc "github-provider" \
  --project "$GCP_PROJECT_ID" \
  --location "global" \
  --workload-identity-pool "github-pool" \
  --display-name "GitHub Actions OIDC Provider" \
  --issuer-uri "https://token.actions.githubusercontent.com" \
  --attribute-mapping "google.subject=assertion.sub,attribute.actor=assertion.actor,attribute.repository=assertion.repository,attribute.ref=assertion.ref" \
  --attribute-condition "assertion.repository == '${GITHUB_REPO}' && assertion.ref == 'refs/heads/main'"

gcloud iam service-accounts add-iam-policy-binding "$DEPLOY_SA" \
  --project "$GCP_PROJECT_ID" \
  --role "roles/iam.workloadIdentityUser" \
  --member "principalSet://iam.googleapis.com/projects/${GCP_PROJECT_NUMBER}/locations/global/workloadIdentityPools/github-pool/attribute.repository/${GITHUB_REPO}"

# Print the exact WIF provider resource name for GitHub variable GCP_WIF_PROVIDER
gcloud iam workload-identity-pools providers describe "github-provider" \
  --project "$GCP_PROJECT_ID" \
  --location "global" \
  --workload-identity-pool "github-pool" \
  --format "value(name)"
```

### 3.3 GitHub Repository Variables & GCP Secrets Inventory

Database credentials **never** live in GitHub repository secrets or git — they stay strictly inside EU-pinned GCP Secret Manager. GitHub Actions stores only non-secret GCP routing identifiers under **Settings → Secrets and variables → Actions → Variables**:

| Name | Store | Required? | Default / Example |
|:---|:---|:---|:---|
| `GCP_PROJECT_ID` | GitHub Actions Variable | Required to enable live deploy | `tempo-backend-prod` |
| `GCP_WIF_PROVIDER` | GitHub Actions Variable | Required to enable live deploy | `projects/<NUM>/locations/global/workloadIdentityPools/github-pool/providers/github-provider` |
| `GCP_DEPLOY_SERVICE_ACCOUNT` | GitHub Actions Variable | Required to enable live deploy | `github-deploy@<PROJECT>.iam.gserviceaccount.com` |
| `GCP_REGION` | GitHub Actions Variable | Optional | `europe-west1` |
| `ARTIFACT_REGISTRY_REPO` | GitHub Actions Variable | Optional | `tempo-backend` |
| `CLOUD_RUN_STAGING_SERVICE` | GitHub Actions Variable | Optional | `tempo-backend-staging` |
| `CLOUD_RUN_STAGING_MIGRATE_JOB` | GitHub Actions Variable | Optional | `tempo-backend-staging-migrate` |
| `GCP_STAGING_RUNTIME_SA` | GitHub Actions Variable | Optional | `tempo-backend-staging-runtime@<PROJECT>.iam.gserviceaccount.com` |
| `GCP_STAGING_MIGRATOR_SA` | GitHub Actions Variable | Optional | `tempo-backend-staging-migrator@<PROJECT>.iam.gserviceaccount.com` |
| `DATABASE_URL_STAGING` | GCP Secret Manager (`europe-west1`) | Required | Neon pooled (`-pooler.`) JDBC URL for `tempo_app` |
| `DATABASE_MIGRATION_URL_STAGING` | GCP Secret Manager (`europe-west1`) | Required | Neon direct (unpooled) JDBC URL for `tempo_migrator` |

When `GCP_PROJECT_ID`, `GCP_WIF_PROVIDER`, or `GCP_DEPLOY_SERVICE_ACCOUNT` are unset, `.github/workflows/deploy-backend.yml` still builds and smoke-tests `backend/Dockerfile` on Ubuntu CI and cleanly skips live GCP deployment.

---

## 4. Migration & Deployment Ordering Rule

### Strict Pre-Deploy Ordering

Every staging and production deployment **MUST** follow this exact sequence (enforced in `.github/workflows/deploy-backend.yml`):

1. **Build & push immutable image** to `europe-west1` Artifact Registry and capture its content digest (`@sha256:...`).
2. **Execute pre-deploy Flyway migrations** (`tempo-backend-<env>-migrate` Cloud Run Job invoking `com.mandrecode.tempo.backend.core.db.MigrateMainKt`) using the **direct unpooled** Neon `DATABASE_MIGRATION_URL` (`tempo_migrator` role) with `--wait` and `--max-retries 0`.
   - Flyway enforces `validateOnMigrate = true`, `baselineOnMigrate = false`, and `cleanDisabled = true` (`clean` can never run).
   - If the migration job exits non-zero, the pipeline **aborts immediately**; the previous Cloud Run revision continues serving 100% of traffic.
3. **Deploy the new Cloud Run service revision** pinned to the same `@sha256:...` digest, receiving **only** the restricted pooled `DATABASE_URL` (`tempo_app` `NOBYPASSRLS`) and `TEMPO_ENV=staging|production`.
   - The Ktor runtime container **never** runs Flyway migrations at startup outside `TEMPO_ENV=development`.
4. **Verify health probes:** confirm HTTP `200 OK` on both `GET /health/live` and `GET /health/ready`.

### Backwards-Compatible Expand/Contract Schema Discipline

Because the previously deployed Cloud Run revision continues handling live requests while step 2 runs — and may immediately receive 100% of traffic again during a rollback — **every migration MUST be backwards-compatible with the currently running revision (`N-1`):**

- **Allowed in a single release (Expand):**
  - Creating new tables, indexes (`CREATE INDEX CONCURRENTLY` on large live tables), views, or functions.
  - Adding nullable columns or columns with a safe `DEFAULT`.
  - Relaxing constraints (e.g., dropping `NOT NULL`).
  - Adding `GRANT SELECT, INSERT, UPDATE, DELETE` and RLS policies for `tempo_app`.
- **Forbidden in the same release as code changes (Contract — split across two releases):**
  - Dropping or renaming a column or table still referenced by revision `N-1`.
  - Tightening a column to `NOT NULL` before revision `N-1` stops writing `NULL`.
  - Changing column types destructively in place.
  - **Required 2-step contract pattern:** Release 1 adds the new column/table and dual-writes/reads; Release 2 (after Release 1 is stable and no rollback to `N-1` is needed) removes the deprecated column/table.

---

## 5. Production Deployment Path

Whether or not production is provisioned yet, production follows the exact same immutable-image architecture with stricter durability, isolation, and promotion controls:

1. **Separate Neon production datastore (Neon Launch, `eu-central-1`):**
   - Upgrade production to **Neon Launch** ($0 base fee, pure usage-based) to enable **7-day continuous Point-In-Time Recovery (PITR)** (`neon branches restore production --timestamp <ISO8601>`).
   - Provision dedicated `tempo_migrator` and `tempo_app` (`NOBYPASSRLS`) credentials stored in EU-pinned GCP Secret Manager (`DATABASE_URL_PROD`, `DATABASE_MIGRATION_URL_PROD`) with separate `tempo-backend-prod-runtime` and `tempo-backend-prod-migrator` service accounts.
2. **Off-vendor daily encrypted `pg_dump` to EU GCS (`europe-west1`):**
   - Create a private GCS bucket `gs://tempo-db-backups-<project>` in `europe-west1` with uniform bucket-level access, default encryption, and a **7-day object lifecycle auto-delete rule** (honoring `#279`'s `<= 30`-day post-deletion SLA).
   - Run a scheduled daily Cloud Run Job (triggered by Cloud Scheduler) that executes `pg_dump --format=custom` against the direct production Neon endpoint, encrypts the dump (e.g., `age` or Cloud KMS), and uploads it to the EU GCS bucket.
3. **Custom domain (`api.<tempo-domain>`) from day one:**
   - Map `api.<tempo-domain>` to `tempo-backend-prod` (Cloud Run domain mapping or EU Global/Regional External HTTPS Load Balancer with managed TLS) so `:app` never hardcodes `*.run.app` and exiting Cloud Run later requires zero Android client changes.
4. **Immutable digest promotion (manual approval or release tag — never rebuild):**
   - Production does **not** auto-deploy on push to `main`.
   - Promote the **exact `@sha256:...` digest** already verified on staging via a manual `workflow_dispatch` or signed backend release tag targeting a GitHub `production` environment with required maintainer approval:

```bash
# Promote a staging-verified digest to production:
export IMAGE_DIGEST="europe-west1-docker.pkg.dev/${GCP_PROJECT_ID}/${AR_REPO}/backend@sha256:<VERIFIED_DIGEST>"

# 1. Run pre-deploy migrations against production Neon direct URL
gcloud run jobs deploy tempo-backend-prod-migrate \
  --project "$GCP_PROJECT_ID" \
  --region europe-west1 \
  --image "$IMAGE_DIGEST" \
  --service-account "tempo-backend-prod-migrator@${GCP_PROJECT_ID}.iam.gserviceaccount.com" \
  --args "com.mandrecode.tempo.backend.core.db.MigrateMainKt" \
  --set-env-vars "TEMPO_ENV=production,LOG_FORMAT=JSON" \
  --set-secrets "DATABASE_MIGRATION_URL=DATABASE_MIGRATION_URL_PROD:latest" \
  --max-retries 0 --task-timeout 5m --cpu 1 --memory 512Mi --quiet

gcloud run jobs execute tempo-backend-prod-migrate \
  --project "$GCP_PROJECT_ID" --region europe-west1 --wait

# 2. Deploy production Cloud Run service with restricted pooled DATABASE_URL_PROD
gcloud run deploy tempo-backend-prod \
  --project "$GCP_PROJECT_ID" \
  --region europe-west1 \
  --image "$IMAGE_DIGEST" \
  --service-account "tempo-backend-prod-runtime@${GCP_PROJECT_ID}.iam.gserviceaccount.com" \
  --port 8080 --cpu 1 --memory 512Mi --cpu-boost \
  --min-instances 0 --max-instances 10 --concurrency 80 --timeout 60s \
  --allow-unauthenticated \
  --set-env-vars "TEMPO_ENV=production,LOG_FORMAT=JSON" \
  --set-secrets "DATABASE_URL=DATABASE_URL_PROD:latest" \
  --quiet
```

---

## 6. Rollback Procedure

### 6.1 Fast Code Rollback (Cloud Run Instant Traffic Shift — < 30 seconds)

Because all schema migrations follow the backwards-compatible expand/contract rule (Section 4), rolling back application code **never** requires a destructive down-migration:

1. **List recent revisions** and identify the last known-healthy revision:

```bash
gcloud run revisions list \
  --project "$GCP_PROJECT_ID" \
  --region europe-west1 \
  --service tempo-backend-staging \
  --format "table(metadata.name,status.conditions[0].status,metadata.creationTimestamp,spec.containers[0].image)"
```

2. **Shift 100% of traffic back to the previous healthy revision:**

```bash
gcloud run services update-traffic tempo-backend-staging \
  --project "$GCP_PROJECT_ID" \
  --region europe-west1 \
  --to-revisions "<PREVIOUS_HEALTHY_REVISION>=100"
```

3. **Verify service recovery:**

```bash
SERVICE_URL="$(gcloud run services describe tempo-backend-staging \
  --project "$GCP_PROJECT_ID" --region europe-west1 --format 'value(status.url)')"

curl --fail --silent --show-error "${SERVICE_URL}/health/live" && echo ""
curl --fail --silent --show-error "${SERVICE_URL}/health/ready" && echo ""
```

### 6.2 Database / Data Recovery Fallback (Only if Data Corruption Occurred)

- **Primary (Neon PITR):** Restore a copy-on-write branch to the timestamp immediately before the bad change (`neon branches restore <branch> --timestamp <ISO8601>`), inspect row integrity, and promote/swap the endpoint.
- **Secondary (Off-vendor `pg_dump`):** Download the latest encrypted archive from `gs://tempo-db-backups-<project>`, decrypt locally, and restore into a clean PostgreSQL 17 instance with `pg_restore --clean --if-exists --no-owner --dbname "$TARGET_DIRECT_URL" backup.dump`.

### 6.3 Rollback Drill Log

> **Status:** Pending live GCP/Neon staging bootstrap (#288). Complete once staging is live and record results below.

| Date (UTC) | Environment | From Revision | Rolled Back To | Time to Healthy `/health/ready` | `pg_restore` Verified? | Notes |
|:---|:---|:---|:---|:---|:---|:---|
| _TBD_ | `staging` | _TBD_ | _TBD_ | _TBD_ | _TBD_ | First live rollback drill |

---

## 7. Cold-Start Measurement Procedure

Cloud Run (`min-instances=0`, `--cpu-boost`) and Neon (auto-suspend after 5 minutes idle) both scale to zero to keep idle hosting at **$0/mo**. Android `WorkManager` background sync tolerates cold starts with a client HTTP connect + read timeout of **>= 15 seconds** ([`docs/design/backend-hosting.md`](../design/backend-hosting.md#5-cold-start-assessment-jdk-25-lts--ktor--neon)).

### How to Measure True Cold vs Warm Latency

1. Wait at least **16 minutes** with zero traffic to staging so both the Cloud Run instance scales to `0` and Neon auto-suspends compute.
2. Run three timed requests against `/health/ready` (exercises both Ktor JVM boot and Neon `SELECT 1` wake-up) and `/health/live`:

```bash
SERVICE_URL="$(gcloud run services describe tempo-backend-staging \
  --project "$GCP_PROJECT_ID" --region europe-west1 --format 'value(status.url)')"

FMT='status=%{http_code} dns=%{time_namelookup}s tcp=%{time_connect}s tls=%{time_appconnect}s ttfb=%{time_starttransfer}s total=%{time_total}s\n'

# Request 1: Cold Cloud Run + Cold Neon
curl -s -o /dev/null -w "cold_ready: $FMT" "${SERVICE_URL}/health/ready"

# Request 2: Warm Cloud Run + Warm Neon
curl -s -o /dev/null -w "warm_ready: $FMT" "${SERVICE_URL}/health/ready"

# Request 3: Warm Liveness (no DB query)
curl -s -o /dev/null -w "warm_live:  $FMT" "${SERVICE_URL}/health/live"
```

3. **Acceptance target:** Combined cold `time_total` comfortably under **5 seconds** (providing > 3× headroom below Android `WorkManager`'s `>= 15 s` timeout). If cold starts exceed ~5 s, follow the mitigation ladder in [`docs/design/backend-hosting.md`](../design/backend-hosting.md#5-cold-start-assessment-jdk-25-lts--ktor--neon) (JDK 25 Project Leyden AOT class-loading cache first, then `min-instances=1` once volume warrants fixed spend).

### Staging Cold-Start Measurements

> **Status:** Pending live GCP/Neon staging bootstrap (#288). Record 3 cold/warm samples after staging goes live.

| Date (UTC) | Image SHA | Cold `/health/ready` `total` | Warm `/health/ready` `total` | Warm `/health/live` `total` | Within `>= 15s` Client Timeout? |
|:---|:---|:---|:---|:---|:---|
| _TBD_ | _TBD_ | _TBD_ | _TBD_ | _TBD_ | _TBD_ |
