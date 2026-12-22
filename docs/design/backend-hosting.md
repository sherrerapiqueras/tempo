# Backend Runtime & Datastore Host Decision

Chooses the production and testing runtime host and PostgreSQL provider for `:backend` (#273),
models cost at realistic solo-maintainer user counts, verifies EU data residency from
[`privacy-and-data-protection.md`](privacy-and-data-protection.md) (#279), evaluates cold starts,
and documents the exit path. Decided in #280; unblocks the deploy pipeline issue (#288).

---

## 1. Decision

| Component | Chosen provider & region | Tiering strategy |
|:---|:---|:---|
| **Backend compute** | **Google Cloud Run** — **`europe-west1` (Belgium, Tier 1)** | Always Free tier (scale-to-zero, startup CPU boost enabled). Custom Tempo-owned API domain (`api.<tempo-domain>`) mapped from day one so clients never hardcode `*.run.app`. |
| **Container registry** | **Google Artifact Registry** — **`europe-west1` (Belgium)** | Free tier (0.5 GB/mo); CI retention policy keeps only recent images. |
| **PostgreSQL datastore** | **Neon Serverless Postgres** — **`eu-central-1` (Frankfurt, AWS EU)** | **Neon Free** ($0/mo) for local, testing, and early internal validation; **Neon Launch** ($0 base fee, pure usage-based, 7-day PITR) for production before public GA. |
| **Off-vendor DB backups** | **Daily encrypted `pg_dump`** → **EU GCS bucket (`europe-west1`)** | 7-day automatic object lifecycle deletion (~$0/mo) for vendor-independent disaster recovery alongside Neon's native 7-day PITR. |

### Why `europe-west1` (Belgium) instead of `europe-west3` (Frankfurt) for Cloud Run?

Google Cloud Run classifies `europe-west1` (Belgium) and `europe-west4` (Netherlands) as **Tier 1**
regions, which map 1:1 against Cloud Run's Always Free monthly credit allowances without regional
price multipliers. `europe-west3` (Frankfurt) is a **Tier 2** region with higher per-unit compute
rates. Deploying Cloud Run in `europe-west1` and Neon in `eu-central-1` (Frankfurt) keeps every
component strictly inside the EU, maximizes free-tier headroom, and incurs only ~5–8 ms RTT between
Belgium and Frankfurt.

### Honest note on Google infrastructure

Using Cloud Run places compute on Google Cloud infrastructure, which sits against an instinct to
avoid Google dependencies. The boundary is clean and intentional:

- This is strictly an **infrastructure** dependency, never a user-facing one.
- No Tempo user needs a Google account to use Shared Lists (anonymous device accounts in #290).
- `:app` bundles **zero** Firebase or Google Cloud SDKs for sync — it speaks plain HTTPS JSON to a
  Tempo-owned custom domain.
- The deployable artefact is a standard OCI Docker container + standard PostgreSQL database, so
  leaving Google Cloud later requires zero application-code changes (see [Section 7](#7-exit-path)).

---

## 2. EU Data Residency Check (Constraint from #279)

[`privacy-and-data-protection.md`](privacy-and-data-protection.md#2-data-residency-constraint-input-to-280)
requires primary compute, primary PostgreSQL, and automated database backups to reside exclusively
inside EU/EEA regions, with backup retention bounded within the ≤ 30-day post-deletion SLA.

| Surface | Location | Residency & retention compliance |
|:---|:---|:---|
| Cloud Run service (testing & prod) | `europe-west1` (Belgium, EU) | EU-only compute |
| Artifact Registry (container images) | `europe-west1` (Belgium, EU) | EU-only artefacts (no user data) |
| Cloud Logging sink (#289) | EU regional log bucket (`europe-west1`) | EU-only; 7–14 day retention; zero user content/tokens/IPs |
| Neon PostgreSQL + WAL PITR | `eu-central-1` (Frankfurt, Germany, EU) | EU-only DB & WAL history; 6-hr (testing/Free) / 7-day (prod/Launch) PITR — strictly within ≤ 30-day SLA |
| Off-vendor `pg_dump` backup bucket | GCS `europe-west1` (Belgium, EU) | EU-only; encrypted; 7-day auto-expiry lifecycle — strictly within ≤ 30-day SLA |

---

## 3. Cost Model (0, 100, and 1,000 Active Shared-List Users)

Pricing checked against published 2026 provider schedules (Cloud Run Tier 1 Always Free: 2M
requests, 180,000 vCPU-s, 360,000 GiB-s/mo; Neon Free: 100 CU-hrs/project/mo, 1 GB storage, 5 GB
egress; Neon Launch: $0 base fee, $0.106/CU-hr, $0.35/GB-mo storage, $0.20/GB-mo WAL history;
GCS standard EU storage: ~$0.02/GB-mo).

### Workload assumptions (shared-list users only; local-only users generate 0 traffic)

- Each active shared-list user averages **10 sync requests/day** (~300 req/month) with ~50–150 ms
  active handler time on 1 vCPU / 512 MiB Cloud Run container (plus occasional cold starts).
- Average stored shared data + tombstones + indexes: **~0.5 MB per active user** (conservative).
- Neon compute auto-suspends after **5 minutes** of inactivity at **0.25 CU** minimum scale (1 CU ≈
  1 vCPU + 4 GB RAM).

### Monthly cost breakdown

| Scale | Requests / mo | DB size & wake time | Cloud Run (`europe-west1`) | Neon Postgres (`eu-central-1`) | Backups (PITR + GCS `pg_dump`) | **Total / mo** |
|:---|:---|:---|:---|:---|:---|:---|
| **0 users** (local/testing + idle prod) | < 1,000 | < 10 MB; awake < 5 hrs/mo | **$0** (Always Free) | **$0** (Neon Free) — or **< $0.50** if prod already on Neon Launch | **$0** (Free 6-hr PITR + GCS < 10 MB) | **$0** (or **< $1** on Launch) |
| **100 active users** | ~30,000 | ~50 MB; awake ~3–6 hrs/day (~25–45 CU-hrs/mo at 0.25 CU) | **$0** (1.5% of 2M free req; < 5% of free vCPU-s) | **$0** on Neon Free, or **~$3–$5** on Neon Launch (recommended for GA) | **< $0.25** (Neon 7-day WAL + 7×50 MB GCS dumps) | **$0** (beta) / **~$3–$6** (GA w/ 7-day PITR) |
| **1,000 active users** | ~300,000 | ~500 MB; awake ~14–20 hrs/day (~110–220 CU-hrs/mo at 0.25–0.5 CU) | **$0** (15% of 2M free req; ~25–35% of free vCPU-s) | **~$12–$24** (Neon Launch compute + storage) | **~$0.50–$2** (7-day WAL history + 7×500 MB GCS dumps) | **~$13–$26** |

### Inflection point to watch

Cloud Run stays **$0** all the way past 1,000 active users (and likely to ~3,000–5,000 active
users). **Neon compute hours** are the first meter to grow once traffic becomes steady enough that
Postgres rarely sleeps. Around **~500–1,000 always-active users** (when Neon crosses ~$10–$15/mo),
a flat-rate **Hetzner Cloud EU VPS** (~€6–€8/mo) becomes cheaper than serverless Postgres. Re-check
the math at that point using [Section 7](#7-exit-path).

---

## 4. Database Backup & Restore Plan (Service-Side)

Two complementary layers protect shared lists without inflating cost:

1. **Neon native PITR (primary, instant recovery):**
   - **Testing / pre-GA:** Neon Free provides a 6-hour continuous restore window, sufficient for
     local development and internal testing.
   - **Production GA:** Neon Launch enables a **7-day continuous PITR window** (`neon branches
     restore production --timestamp <ISO8601>`). Because Neon restores via copy-on-write branching,
     a bad migration or accidental bulk delete can be inspected on a restored branch before
     promoting it.
2. **Off-vendor daily encrypted `pg_dump` (secondary, vendor-independent DR):**
   - A scheduled daily job (GitHub Actions or Cloud Scheduler + Cloud Run job) runs `pg_dump
     --format=custom` against production, encrypts the archive, and uploads it to an EU-only GCS
     bucket (`europe-west1`) configured with a **7-day lifecycle auto-delete rule**.
   - Cost is effectively **$0/mo** at < 1 GB/day.
   - Protects against a Neon regional outage or account issue and guarantees the restore path is
     continuously exercised on standard PostgreSQL tooling.
   - **Restore verification:** Test a full `pg_restore` into a clean local/testing Postgres
     instance as part of #288's rollback drill and periodically after schema migrations.

---

## 5. Cold-Start Assessment (JDK 25 LTS + Ktor + Neon)

Scaling both Cloud Run and Neon to zero introduces two cold-start sources when the first request
arrives after an idle gap:

- **Cloud Run JDK 25 LTS + Ktor startup:** typically **1–3 seconds** with Cloud Run's **startup
  CPU boost** enabled (and layered JRE 25 container + lean Ktor 3.x plugin set, no Spring/heavy
  reflection).
- **Neon compute wake-up:** typically **300–500 ms** on the first query after 5 minutes idle.
- **Combined worst-case cold request:** **~1.5–4 seconds**.

### Why this is acceptable for Tempo 2.0

1. **Background-driven sync:** Most sync traffic originates from Android `WorkManager` background
   runs (#294) with zero UI blocking. Client HTTP timeouts should allow **≥ 15 seconds** connect +
   read timeout so cold starts never trigger spurious retries.
2. **Interactive requests:** Only rare user-initiated actions (creating a share invite, joining a
   shared list, linking Google/Apple, exporting/deleting an account) wait synchronously on the
   network, where a 1.5–3 s progress indicator on an occasional cold start is acceptable.
3. **Measure, don't assume (#288):** `#288` must measure actual cold-start latency on testing and
   confirm it matches client timeout assumptions.
4. **Clear mitigation ladder if cold starts ever hurt UX:**
   - First: **JDK 25 LTS built-in optimizations** — Project Leyden AOT class loading & linking cache
     (JEP 483 / JEP 514, generated at Docker image build time) and Compact Object Headers
     (`-XX:+UseCompactObjectHeaders`, JEP 519), which cut startup latency and memory footprint with
     zero code changes.
   - Second: set `min-instances = 1` on Cloud Run (or migrate to a flat-rate Hetzner VPS) once
     user volume justifies a modest fixed monthly cost.
   - Third: GraalVM native image (only if ever truly needed; high build/maintenance complexity,
     deliberately avoided in 2.0).

---

## 6. Alternatives Evaluated

| Option (EU region) | 0 users | 100 users | 1,000 users | Scale-to-zero? | Why not chosen for 2.0 |
|:---|:---|:---|:---|:---|:---|
| **Hetzner Cloud VPS** (Germany `fsn1`/`nbg1`, CAX11/CX23 + IPv4 + 7-day automated backups) | ~€6–€8/mo | ~€6–€8/mo | ~€6–€8/mo | No | Strongest pure-EU privacy story and cheapest at ≥ 1,000 users, **but** non-zero cost at 0 users and shifts OS patching, TLS/Caddy, Postgres upgrades, firewall, and uptime ops onto a solo maintainer before product-market fit. **Designated #1 exit target** if serverless costs grow. |
| **Fly.io** (`fra`/`ams`) | ~$38+/mo (Managed PG) or ~$5–$10 (DIY PG) | ~$38+/mo | ~$38+/mo | App yes; Managed PG no | Free allowances are gone; managed Postgres starts ~$38/mo and DIY Postgres volumes don't scale cleanly to zero. |
| **Railway** (EU Amsterdam) | ~$5–$15/mo (Hobby + PG) | ~$10–$20/mo | ~$20–$40/mo | App yes; PG stays warm | No permanent $0 tier for a persistent Postgres service. |
| **Render** (EU Frankfurt) | $0 for 30 days, then ~$13+/mo (Web + PG) | ~$13–$26/mo | ~$26–$60/mo | Free web only; paid PG never | Free Postgres expires after 30 days; paid tiers are flat-rate always-on and more expensive than Hetzner for the same steady-state cost. |
| **Firebase** — Cloud Functions v2 / Data Connect (Cloud SQL) / Firestore + Auth (`europe-west1` / `eur3`) | $0 (Firestore Spark) or $0 for 3 mo then ~$9.37+/mo (Data Connect Cloud SQL) | $0–$5 (Firestore) or ~$10+ (Cloud SQL) | $5–$15 (Firestore) or ~$15+ (Cloud SQL) | Functions & Firestore yes; Cloud SQL no | Three blockers: (1) Cloud Functions v2 does not run Kotlin/Ktor; (2) Data Connect's Cloud SQL has no permanent free tier or scale-to-zero; (3) Firestore is a NoSQL document store without relational SQL transactions/foreign keys/cascades, clashing with `#29`'s server-side 3-way merge and `#293`'s transactional account deletion while creating severe client+server Firebase SDK lock-in. |

---

## 7. Exit Path (Migrating Off Cloud Run and/or Neon)

Because `:backend` is a standard OCI container, Postgres uses standard SQL/migrations, and mobile
clients talk only to a Tempo-owned custom domain (`api.<tempo-domain>`), leaving either or both
providers requires **zero Android client changes**:

### Leaving Neon (e.g., to Hetzner self-managed Postgres or another EU Postgres host)

1. Provision target PostgreSQL instance (matching major version) in an EU region.
2. Put API in brief read-only/maintenance mode (returns `503` retryable error code per #287 —
   Android `WorkManager` retries automatically without data loss) **or** use PostgreSQL logical
   replication for near-zero-downtime cutover.
3. Run `pg_dump --format=custom` from Neon (or verify the latest daily dump) and `pg_restore` into
   the target Postgres instance.
4. Update `DATABASE_URL` secret on Cloud Run, deploy/restart revision, verify readiness probe
   (`/health/ready`), and lift maintenance mode.
5. Keep Neon paused for 7 days as rollback safety, then delete the Neon project.

### Leaving Cloud Run (e.g., to Hetzner Cloud VPS with Docker + Caddy)

1. Provision EU VPS (e.g., Hetzner Germany `fsn1`/`nbg1`), configure firewall, Caddy (automatic
   TLS), and pull the exact same OCI image from GHCR (or mirror from Artifact Registry).
2. Pass the same environment variables (`DATABASE_URL`, JWT signing keys, OAuth client IDs) and
   verify `/health/live` and `/health/ready`.
3. Point `api.<tempo-domain>` DNS (with low TTL set 24 hours ahead) to the new host.
4. Update `.github/workflows/` deploy job to target the new host; decommission Cloud Run service
   once traffic drains.

---

## 8. Operational & CI Implications (Inputs to #286, #288, #289)

- **Connection pooling (#286):** Use Neon's built-in PgBouncer pooled connection string for Ktor
  runtime queries (handling Cloud Run concurrency bursts cleanly) and the direct (unpooled) Neon
  connection string strictly for running schema migrations at deploy time (#288).
- **CI deployment (#288):** GitHub Actions authenticates to GCP via Workload Identity Federation
  (keyless OIDC, no static JSON keys), builds and pushes the layered container to Artifact Registry
  (`europe-west1`), runs migrations against Neon (`eu-central-1`), and deploys to Cloud Run
  (`europe-west1`).
- **Testing isolation (#288):** Use a dedicated Cloud Run testing service (`tempo-backend-testing`) + Neon `testing` branch
  (or separate Neon Free project) so testing never touches production data.
- **Alerting (#289):** Cloud Monitoring uptime check on `/health/ready` + error-rate alert routed
  to maintainer email, plus GCP and Neon monthly billing budget alerts (e.g. $5 / $15 / $30) so
  unexpected usage spikes are caught immediately.
