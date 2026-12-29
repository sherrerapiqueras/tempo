# Design

## Context

See `proposal.md` for motivation and scope. Current `:backend` state on `origin/main` (`0369e613`):
- Plain-JVM JDK 25 Ktor 3.6.3 service (`com.mandrecode.tempo.backend`), manual composition root in `AppDependencies.kt`, zero runtime DI.
- PostgreSQL 17 + Exposed v1 (`exposed-core`, `exposed-jdbc`, `exposed-json`, `exposed-kotlin-datetime`) + HikariCP + Flyway (`V1`–`V4`) with `tempo_migrator` (owner) vs restricted `tempo_app` (`NOBYPASSRLS`) and `DatabaseClient.inAccountTransaction` (`set_config('app.current_account_id', ?, true)`).
- Existing seams: `ErrorCode.kt` already defines `SYNC_CURSOR_EXPIRED` (`410`), `INBOX_NOT_SHAREABLE` (`422`), `CONFLICT` (`409`), `FORBIDDEN` (`403`), `VALIDATION_FAILED` (`422`); `BackendMetrics` already defines `recordSyncPushAccepted`, `recordSyncConflictResolved`, `recordSyncBatchRejected`; `AUTH_SCHEME_BEARER` issues `DevicePrincipal(accountId, deviceId)`.
- Contract & design docs: `api/openapi.yaml` (v1.0.0), `docs/design/conflict-resolution.md` (`#29`), `docs/design/sync-boundary.md` (`#278`), `docs/agents/BACKEND.md`.
- Client prerequisites (`#659`) already landed `rank`, `spawnEpoch`, deterministic UUIDv5 spawns, `synced_records`, and post-sync undo on `:app`.
- **Constraint:** `#298` (category ownership/sharing HTTP routes) and `#299` (invites) are still open, so `#296` introduces the minimal `category_memberships` table and repository seam needed for RLS, pull `memberships`, and push authorization without building `/share` or `/invites` HTTP endpoints.

## Goals / Non-Goals

**Goals:**
- Guarantee zero missed writes on delta pull under concurrent, out-of-order PostgreSQL transactions.
- Guarantee genuine push idempotency across retries and concurrent duplicate submissions.
- Enforce deterministic 3-way field-level merge, atomic field groups, `+5 min` clock clamping, delete-wins tombstones, cascades, and UUIDv5 spawn convergence inside PostgreSQL transactions.
- Enforce structural multi-tenant isolation in PostgreSQL RLS (`ENABLE` + `FORCE`) in addition to service-layer role checks.
- Stay 100% compliant with `api/openapi.yaml` v1.0.0 and `:backend` quality gates (ktlint, zero-baseline detekt, 80% line / 70% branch Kover, real Postgres 17 Testcontainers).

**Non-Goals:**
- Sharing/membership/invite HTTP routes (`#298`, `#299`), OpenAPI contract test suite (`#297`), Android sync engine (`#294`), realtime push (`#311`), external cron scheduler for purge, or 2.1/3.0 entity persistence.
- Any `:app` change or Android scheduler side effect (`:backend` executes pure PostgreSQL transactions; client alarm/WorkManager scheduling happens later in `#294` on apply).

## Decisions

### 1. Package Layout (`features/sync/`)

Mirror `features/accounts/` inside `com.mandrecode.tempo.backend.features.sync`:
- `domain/model/` — pure Kotlin models (`CategoryRole`, `SyncEntityType`, `SyncCursor`, `FieldMeta`, `SyncCategory`, `SyncTaskSection`, `SyncTask`, `SyncTombstone`, `SyncScopeRemoval`, `SyncMergeResult`) using `kotlin.time.Instant` / `kotlinx-datetime` (zero `java.time`).
- `domain/repository/` — `SyncRepository`, `CategoryMembershipRepository`, `SyncIdempotencyRepository`.
- `domain/service/` — pure `SyncMergeEngine` (3-way field merge, atomic groups, `+5 min` clamp, `(effectiveUpdatedAt, actorId)` tie-breaker), `SyncPatchValidator` (strict `JsonObject` presence parsing, `additionalProperties: false`, OpenAPI lengths/patterns/Inbox UID guard), `SyncCursorCodec` (HMAC-SHA256 base64url encoder/decoder).
- `application/` — `SyncService` (orchestrates pull/push transactions, idempotency, metrics, cursor validation) and `SyncRateLimiters`.
- `data/table/` — Exposed SQL DSL tables matching `V5__create_sync_tables.sql`.
- `data/repository/` — `PostgresSyncRepository`, `PostgresCategoryMembershipRepository`, `PostgresSyncIdempotencyRepository`.
- `dto/` — `@Serializable` DTOs matching `api/openapi.yaml` (`SyncPullResponse`, `SyncPushRequest`, `SyncPushResponse`, `SyncRecordEnvelope`, `SyncPushMutation`, `CategoryRecord`, `TaskSectionRecord`, `TaskRecord`, `CategoryMembershipSummary`, `SyncItemError`, etc.).
- `routes/` — `Route.syncRoutes(...)` registering `GET /v1/sync/pull` and `POST /v1/sync/push` inside `authenticate(AUTH_SCHEME_BEARER)`.
- Wire `SyncService` and `SyncRateLimiters` explicitly in `AppDependencies.kt` and `core/http/Plugins.kt`. Add `ForbiddenException`, `ConflictException`, and `SyncCursorExpiredException` to `core/http/ApiException.kt`.

### 2. Flyway Migration `V5__create_sync_tables.sql`

No sequential integer entity PKs; UUID keys on entity tables, `TIMESTAMPTZ` for server timestamps, `BIGINT` epoch-ms for synced client/effective `updated_at` / `created_at` / `deleted_at` (matching `api/openapi.yaml` `int64` contract verbatim so millisecond LWW precision never drifts):

- `sync_change_seq` (`BIGINT` sequence, `START 1`, granted `USAGE, SELECT` to `tempo_app`).
- `category_memberships`:
  - `category_uid UUID NOT NULL`
  - `account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE CASCADE`
  - `role TEXT NOT NULL CHECK (role IN ('OWNER', 'EDITOR', 'VIEWER'))`
  - `joined_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`
  - `joined_txid xid8 NOT NULL`
  - `joined_seq BIGINT NOT NULL`
  - `PRIMARY KEY (account_id, category_uid)`
  - Index `idx_category_memberships_category_uid ON category_memberships (category_uid)`
  - Index `idx_category_memberships_account_joined ON category_memberships (account_id, joined_txid, joined_seq)`
  - RLS: `ENABLE` + `FORCE`, policy `account_id = public.app_current_account_id()`. (Note: zero cross-reference back to `sync_categories`, eliminating RLS recursion!)
- `sync_categories`:
  - `uid UUID PRIMARY KEY` (`CHECK (uid <> '00000000-0000-4000-8000-000000000001')` structural Inbox guard!)
  - `name TEXT NOT NULL CHECK (length(btrim(name)) > 0 AND length(name) <= 200)`
  - `color TEXT NULL`, `icon TEXT NULL`, `sections_enabled BOOLEAN NOT NULL DEFAULT FALSE`
  - `rank TEXT NOT NULL CHECK (length(rank) BETWEEN 1 AND 128 AND rank ~ '^[!-~]+$')`
  - `created_at_ms BIGINT NOT NULL`, `updated_at_ms BIGINT NOT NULL`
  - `version BIGINT NOT NULL CHECK (version >= 1)`
  - `field_meta JSONB NOT NULL` (map of field key -> `{ "v": Long, "t": Long, "a": String }`)
  - `change_txid xid8 NOT NULL`, `change_seq BIGINT NOT NULL`
  - Index `idx_sync_categories_change ON sync_categories (change_txid, change_seq)`
- `sync_task_sections`:
  - `uid UUID PRIMARY KEY`, `category_uid UUID NOT NULL` (no hard FK to allow explicit tombstone handling & clean cascade ordering; validated under category row lock)
  - `name TEXT NOT NULL`, `rank TEXT NOT NULL`
  - `created_at_ms BIGINT NOT NULL`, `updated_at_ms BIGINT NOT NULL`
  - `version BIGINT NOT NULL CHECK (version >= 1)`, `field_meta JSONB NOT NULL`
  - `change_txid xid8 NOT NULL`, `change_seq BIGINT NOT NULL`
  - Indexes: `(category_uid)`, `(change_txid, change_seq)`
- `sync_tasks`:
  - `uid UUID PRIMARY KEY`, `category_uid UUID NOT NULL`, `section_uid UUID NULL`, `parent_task_uid UUID NULL`
  - `title TEXT NOT NULL`, `description TEXT NOT NULL`
  - `is_completed BOOLEAN NOT NULL`, `completed_at TEXT NULL` (ISO local date-time string matching `api/openapi.yaml` so timezone never shifts!)
  - `priority TEXT NULL CHECK (priority IN ('HIGH', 'MEDIUM', 'LOW'))`
  - `reminder_date TEXT NULL` (ISO local date-time string)
  - `periodicity TEXT NULL CHECK (periodicity IN ('HOURLY', 'DAILY', 'WEEKLY', 'MONTHLY', 'YEARLY'))`
  - `periodicity_interval INTEGER NOT NULL DEFAULT 1 CHECK (periodicity_interval >= 1)`
  - `repeat_days JSONB NULL` (unique sorted ints `1..7`), `month_day_option TEXT NULL CHECK (month_day_option IN ('SAME_DAY', 'FIRST_DAY', 'LAST_DAY'))`
  - `periodicity_end_date TEXT NULL` (`YYYY-MM-DD`)
  - `rank TEXT NOT NULL`, `next_instance_uid UUID NULL`, `spawn_epoch INTEGER NOT NULL DEFAULT 0 CHECK (spawn_epoch >= 0)`
  - `created_at_ms BIGINT NOT NULL`, `updated_at_ms BIGINT NOT NULL`
  - `version BIGINT NOT NULL CHECK (version >= 1)`, `field_meta JSONB NOT NULL`
  - `change_txid xid8 NOT NULL`, `change_seq BIGINT NOT NULL`
  - Indexes: `(category_uid)`, `(category_uid, section_uid)`, `(parent_task_uid)`, `(next_instance_uid)`, `(change_txid, change_seq)`
- `sync_tombstones`:
  - `uid UUID NOT NULL`, `entity_type TEXT NOT NULL CHECK (entity_type IN ('CATEGORY', 'TASK_SECTION', 'TASK'))`
  - `category_uid UUID NOT NULL`
  - `version BIGINT NOT NULL CHECK (version >= 1)`
  - `deleted_at_ms BIGINT NOT NULL`
  - `purged_after TIMESTAMPTZ NOT NULL` (`NOW() + INTERVAL '180 days'` for purge helper)
  - `change_txid xid8 NOT NULL`, `change_seq BIGINT NOT NULL`
  - `PRIMARY KEY (uid, entity_type)`
  - Indexes: `(category_uid, change_txid, change_seq)`, `(change_txid, change_seq)`, `(deleted_at_ms)`
- `sync_scope_removals` (for cross-category task moves):
  - `category_uid UUID NOT NULL`, `uid UUID NOT NULL`, `entity_type TEXT NOT NULL CHECK (entity_type IN ('TASK_SECTION', 'TASK'))`
  - `version BIGINT NOT NULL CHECK (version >= 1)`, `removed_at_ms BIGINT NOT NULL`
  - `change_txid xid8 NOT NULL`, `change_seq BIGINT NOT NULL`
  - `PRIMARY KEY (category_uid, uid, entity_type)`
  - Indexes: `(category_uid, change_txid, change_seq)`, `(change_txid, change_seq)`, `(removed_at_ms)`
- `sync_push_idempotency`:
  - `account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE CASCADE`
  - `idempotency_key UUID NOT NULL`
  - `request_hash TEXT NOT NULL` (hex SHA-256 of raw JSON body or canonical payload)
  - `response_json JSONB NOT NULL`
  - `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`
  - `expires_at TIMESTAMPTZ NOT NULL`
  - `PRIMARY KEY (account_id, idempotency_key)`
  - Index `(expires_at)` for purge helper
  - RLS: `ENABLE` + `FORCE`, policy `account_id = public.app_current_account_id()`
- `sync_purge_watermark`:
  - `id SMALLINT PRIMARY KEY CHECK (id = 1)`
  - `min_valid_txid xid8 NOT NULL DEFAULT '0'::xid8`
  - `min_valid_at TIMESTAMPTZ NOT NULL DEFAULT TIMESTAMPTZ '1970-01-01T00:00:00Z'`
  - `tombstone_retention_days INTEGER NOT NULL DEFAULT 180`
  - Single seeded row `(1, '0'::xid8, '1970-01-01T00:00:00Z', 180)`. `tempo_app` receives `SELECT` only.

**Membership-based RLS on `sync_categories`, `sync_task_sections`, `sync_tasks`, `sync_tombstones`, `sync_scope_removals`:**
- `FOR SELECT`: `EXISTS (SELECT 1 FROM public.category_memberships m WHERE m.category_uid = <table>.category_uid AND m.account_id = public.app_current_account_id())`
- `FOR INSERT` / `FOR UPDATE` / `FOR DELETE`: same check adding `AND m.role IN ('OWNER', 'EDITOR')` (with `sync_categories` `DELETE` restricted to `m.role = 'OWNER'`; service layer enforces full role matrix too).
- **Note on `sync_tasks` / `sync_tombstones` moves between categories**: moving a task from `A` to `B` succeeds under RLS only when the caller holds `OWNER`/`EDITOR` membership in **both** `A` (passes `USING`) and `B` (passes `WITH CHECK`), structurally enforcing `conflict-resolution.md` §4!

### 3. Non-Skipping Monotonic Cursor (`xid8`, `seq`) + Newly Joined Category Backfill

Why not a plain timestamp or plain `BIGSERIAL` sequence?
- Timestamps skip rows under clock skew and equal-millisecond concurrent writes.
- A bare `BIGSERIAL` sequence skips rows when T1 allocates `seq = 101`, T2 allocates `seq = 102` and commits first, and a pull reads `102` and advances the cursor past `101`.

**Chosen design:** Every row write stamps `(change_txid = pg_current_xact_id(), change_seq = nextval('sync_change_seq'))`. Pull computes a frozen snapshot frontier `xmin = pg_snapshot_xmin(pg_current_snapshot())` (64-bit `xid8`, never wraps, works with PgBouncer transaction pooling and `tempo_app`).
- **Invariant:** No open transaction in PostgreSQL can ever hold an XID `< xmin`. Therefore every row with `change_txid < xmin` is permanently committed and visible, and filtering `change_txid < xmin` makes skipped writes mathematically impossible (even when concurrent transactions acquire locks or sequence values out of order).
- **Trade-off:** An unrelated long-running write transaction holding an old `xmin` could briefly delay newly committed changes from advancing the frontier. Keep all DB write transactions short (no remote HTTP calls inside transactions).
- **Opaque signed cursor format:** `base64url(payloadJson) + "." + base64url(HMAC-SHA256(cursorSecret, payloadJson))` (stays ~120–240 chars, well within OpenAPI `maxLength: 512`), where `cursorSecret` is derived via domain-separated HMAC-SHA256 from `AUTH_TOKEN_PEPPER` (zero new env vars!).
  - Idle cursor: `{"v":1,"t":"<txid>","s":<seq>,"i":<issuedAtMs>}`
  - Paging cursor (`hasMore = true`): `{"v":1,"t":"<baseTxid>","s":<baseSeq>,"w":"<ceilingTxid>","pt":"<pageTxid>","ps":<pageSeq>,"pe":"<entityType>","pu":"<uid>","f":<fullResync>,"i":<issuedAtMs>}`
  - When `hasMore = false`, collapses cleanly to `{"v":1,"t":"<ceilingTxid - 1>","s":<maxLongOrSeq>,"i":<serverNowMs>}` so the next pull starts strictly at `change_txid >= ceilingTxid` (or wait: store `("t": ceilingTxid - 1, "s": Long.MAX_VALUE)` so `> (t, s)` matches `change_txid >= ceilingTxid` precisely without ever dropping a row written at `ceilingTxid` — and guard `ceilingTxid == 0`!).
  - **Joined-category backfill:** `category_memberships` records `(joined_txid, joined_seq)` at membership creation. During an incremental pull starting at base `(t, s)` with ceiling `w = xmin`:
    - Include rows where `change_txid < w` AND `( (change_txid, change_seq) > (t, s) OR membership.joined_txid > t OR (membership.joined_txid = t AND membership.joined_seq > s) )`.
    - Because `t` and `s` remain fixed in the paging cursor until `hasMore = false`, even a newly joined category with > `limit` rows streams completely across pages without missing a single row!
    - For `sync_scope_removals`: suppress a removal envelope for `(uid, entityType)` in Category A if the caller is currently a member of the category where the live row resides (or return the latest state cleanly so the task stays alive on dual-member clients and disappears on A-only clients!).
- **Push response cursor safety:** `POST /v1/sync/push` MUST NOT advance past unpulled changes from other devices. It returns the client's validated request cursor verbatim (or if `cursor` was `null`, an initial zero cursor `{"v":1,"t":"0","s":0,"i":<serverNowMs>}`) so the client's next `GET /v1/sync/pull` cleanly observes concurrent edits.
- **180-day expiry check:** On `pull` (when `!fullResync && cursor != null`) and `push` (when `cursor != null`), verify HMAC signature (`400 INVALID_REQUEST` on failure), then check `cursor.issuedAtMs < serverNowMs - 180d` OR `cursor.baseTxid < purgeWatermark.minValidTxid` -> `410 SYNC_CURSOR_EXPIRED`.

### 4. Push Transaction Boundaries, Locking, Idempotency & Data Invariants

**Transaction boundary note:** `:backend` runs purely synchronous PostgreSQL transactions inside `DatabaseClient.inAccountTransaction(principal.accountId)` (on `Dispatchers.IO`) with zero external network calls and zero Android scheduler side effects.

1. **Pre-transaction validation (route/service):**
   - Enforce `accountId`-keyed rate limit (`SyncRateLimiters`).
   - Read raw request bytes capped at `1_048_576` bytes (`1 MiB`); reject larger bodies with `400 INVALID_REQUEST` (matching `api/openapi.yaml` which lists `400`/`422`, not `413`).
   - Decode `SyncPushRequest` strictly; verify `mutations.size in 1..100` (`422 VALIDATION_FAILED` if violated), valid `idempotencyKey` UUID, and valid non-expired `cursor` if present (`400` / `410`).
   - Compute `requestHash = sha256Hex(rawBodyBytes)` (canonicalized or exact JSON bytes — wait: canonicalizing parsed JSON avoids whitespace differences on legitimate retries, while hashing `rawBodyBytes` is simpler and exact retries reuse identical JSON; canonicalizing `SyncPushRequest` with normalized key order guarantees both!).
2. **Inside one `inAccountTransaction(principal.accountId)`:**
   - Verify caller device is still active (`devices.findById(scope, principal.deviceId)`), throwing `401 UNAUTHORIZED` if revoked (matching `AccountLinkingService` / `AccountLifecycleService`).
   - Acquire `pg_advisory_xact_lock(hashtextextended(accountId || ':' || idempotencyKey, 0))` to serialize concurrent identical retries.
   - Check `sync_push_idempotency` for `(accountId, idempotencyKey)` where `expires_at > now`:
     - If found and `request_hash == requestHash` -> return cached `SyncPushResponse` immediately (`200 OK`, zero mutations applied).
     - If found and `request_hash != requestHash` -> throw `ConflictException` (`409 CONFLICT`).
   - Pre-collect all referenced `category_uid`s (from mutations and existing rows) and acquire deterministic `SELECT ... FROM sync_categories WHERE uid IN (...) ORDER BY uid ASC FOR UPDATE` (plus advisory locks on `(category_uid)` sorted ASC when needed) to prevent deadlocks and serialize concurrent edits/cascades on the same category!
   - Process each mutation in request order:
     - **Sync boundary check:** reject non-2.0 `entityType` (`VALIDATION_FAILED`); reject `INBOX_UID` (`00000000-0000-4000-8000-000000000001`) with `INBOX_NOT_SHAREABLE`.
     - **Authorization check:** verify membership & role in source and (if moving) destination category (returns `REJECTED` with `FORBIDDEN` if missing or insufficient role).
     - **Patch parsing (`JsonObject`):** verify exact field names (`additionalProperties: false`), types, patterns, length limits, ISO local date-time / `YYYY-MM-DD` strings, unique `repeatDays` in `1..7`, `rank` matching `^[!-~]+$`, `periodicityInterval >= 1`, `spawnEpoch >= 0`, and atomic group completeness (`Completion`: `isCompleted` + `completedAt`; `Recurrence`: `periodicity` + `periodicityInterval` + `repeatDays` + `monthDayOption` + `periodicityEndDate`; `Placement`: `categoryUid` + `sectionUid`).
     - **Data invariants for recurrence & reminders:**
       - `reminderDate`, `completedAt`, and `periodicityEndDate` are stored verbatim as ISO-8601 local strings (no UTC conversion or timezone drift).
       - Concurrent recurring-task spawns pushing `baseVersion = 0` for the same deterministic UUIDv5 `uid` never fail with unique violation — row is fetched under lock and merged against `baseVersion = 0` (`MERGED`).
       - `spawnEpoch` is stored monotonically and merged per field; dangling `nextInstanceUid` referencing a tombstoned task is nulled on apply/cascade (non-fatal).
     - **Tombstone & cascade rules:**
       - Global tombstone exists for `(uid, entityType)` -> discard `UPSERT`, return `TOMBSTONED` with tombstone envelope (delete-wins).
       - `TASK` `UPSERT` targeting a tombstoned `categoryUid` -> `REJECTED` (`CONFLICT` or `NOT_FOUND`).
       - `TASK` `UPSERT` targeting a tombstoned `sectionUid` in the same category -> coerce `sectionUid = null` and allow task to survive.
       - `TASK` `UPSERT` referencing a tombstoned `parentTaskUid` -> discard/tombstone orphan subtask (`TOMBSTONED` if tombstoned, or tombstone it and return `TOMBSTONED`).
       - `TASK_SECTION` `DELETE` -> delete section, insert tombstone at `version + 1`, clear `section_uid = NULL` on tasks in that section (incrementing their `version`, `field_meta["placement"]`, `change_txid`, `change_seq`).
       - `TASK` `DELETE` -> `WITH RECURSIVE` finds all descendant subtasks, deletes and tombstones each at `version + 1`, clears `next_instance_uid = NULL` on any task pointing to deleted UIDs.
       - `CATEGORY` `DELETE` -> `OWNER`-only; tombstones category, sections, and tasks in the category (retaining memberships until purge or `#298` decision so members pull the tombstone; see Pending Decisions).
       - Task move `categoryUid: A -> B` -> requires `OWNER`/`EDITOR` in both `A` and `B`, clears `sectionUid` unless valid in `B`, writes `sync_scope_removals(category_uid = A, uid, 'TASK', version, ...)` so A-only members delete their local copy without creating a global tombstone.
     - **3-way merge & clock clamp:**
       - `effectiveUpdatedAt = min(clientUpdatedAt, serverNowMs + 300_000L)`.
       - `actorId = principal.deviceId.toString()` (canonical lowercase UUID; breaks ties even across two devices on the same account).
       - Fast path (`baseVersion == current.version`, or `baseVersion == 0` on new row): apply all fields, `version = current.version + 1` (or `1`), stamp `field_meta`, status `APPLIED`.
       - Merge path (`baseVersion < current.version`, including `baseVersion == 0` on existing row): per field or atomic group `f`, accept if `current.fieldMeta[f].v <= baseVersion`, else compare `(effectiveUpdatedAt, actorId)` descending; bump `version` only if at least one field/group won; status `MERGED`.
       - `baseVersion > current.version`: `REJECTED` with `CONFLICT`.
   - Persist `(accountId, idempotencyKey, requestHash, responseJson, expiresAt = now + 7 days)` in `sync_push_idempotency` (replacing expired row if `expires_at <= now`).
   - Return `SyncPushResponse` and emit `BackendMetrics` counters (`recordSyncPushAccepted`, `recordSyncConflictResolved`, `recordSyncBatchRejected`).

### 5. Confirmed Decisions

All 5 decisions were confirmed by the user before implementation:

1. **1A — Creating a brand-new `CATEGORY` via `POST /v1/sync/push` (`baseVersion = 0`):** **REJECT** with per-item `REJECTED` (`FORBIDDEN`), requiring `POST /v1/categories/{categoryUid}/share` from `#298` first (strictly matching `sync-boundary.md` and `api/openapi.yaml`).
2. **`CATEGORY` mutation & delete permissions (`OWNER` vs `EDITOR`):** `VIEWER` read-only; `EDITOR` may mutate `TASK` and `TASK_SECTION` only; `CATEGORY` `UPSERT`/`DELETE` are **`OWNER`-only**. `CATEGORY` `DELETE` creates a tombstone (cascading to sections and tasks) while retaining `category_memberships` rows until purge so other members receive the deletion on pull (distinct from `#298`'s `unshare` which purges).
3. **Cross-category task move (`A -> B`) visibility for A-only members:** Add `sync_scope_removals` table so A-only members receive `deleted = true` without globally tombstoning the live task in `B` (dual members have the removal suppressed and see the live task in `B`).
4. **Tie-breaker `actorId`, cursor signing, and non-member error code:** `actorId = principal.deviceId.toString()` (canonical lowercase UUID), HMAC-SHA256 cursor derived via domain-separated HMAC from `AUTH_TOKEN_PEPPER` (no new env var), and uniform per-item `REJECTED` with `FORBIDDEN` on unauthorized/non-member category writes.
5. **Scope boundary vs `#298` and purge scheduling:** `#296` delivers only `GET /v1/sync/pull`, `POST /v1/sync/push`, `V5` schema (including `category_memberships`), and repository purge helpers (`purgeExpiredTombstones`, `purgeExpiredIdempotencyKeys`) — no `/share` HTTP route and no external cron/scheduler job in this change.

### 6. Observability, Rate Limiting & Error Handling

- `SyncRateLimiters` (keyed by `accountId`): `syncPull` (default `120/min`) and `syncPush` (default `60/min`).
- `BackendMetrics`:
  - `recordSyncPushAccepted(appliedOrMergedCount)` when at least one mutation applies/merges/tombstones
  - `recordSyncConflictResolved("three_way_merge")`, `("lww_clamped")`, `("delete_wins")` (low-cardinality fixed strings only!)
  - `recordSyncBatchRejected(errorCode)` on `400`/`409`/`410`/`422`/`429` batch rejections
- Privacy: never log request bodies, task titles/descriptions, category names, cursor strings, `idempotencyKey`, or `accountId` in info/warn logs (matching `LogFormatEncoder` / `CallLogging` rules).
- `Cache-Control: no-store` on both `GET /v1/sync/pull` and `POST /v1/sync/push` responses.

## Risks / Trade-offs

- **[Risk] Long-running unrelated DB transaction stalls `pg_snapshot_xmin`** → Keep every backend DB transaction short and free of network calls; Neon/Postgres pool monitors (`HikariPoolMetricsCollector` + slow-query logs) surface stalled transactions quickly.
- **[Risk] Deadlocks across concurrent pushes touching multiple shared categories** → Sort and lock all referenced `category_uid` rows deterministically (`ORDER BY uid ASC FOR UPDATE`) before entity mutations.
- **[Risk] `AUTH_TOKEN_PEPPER` rotation invalidates existing signed cursors** → Clients receiving `400 INVALID_REQUEST` on a cursor can recover via `fullResync=true`; acceptable since pepper rotation is an exceptional security event (document in runbook if rotated).
- **[Risk] `explicitNulls = false` in `AppDependencies.defaultJson()` omits `null` fields** → Compatible with OpenAPI 3.1 `required` sets (all nullable fields are optional in `SyncRecordEnvelope` and `TaskRecord`); verify serialized payloads against `api/openapi.yaml` in route tests.
- **[Risk] `category_memberships` grows if an account hard-deletes while other members remain** → `ON DELETE CASCADE` cleanly deletes the account's own membership and idempotency rows; multi-member ownership transfer is explicitly tracked for `#298`.

## Migration Plan

1. Deploy `V5__create_sync_tables.sql` via pre-deploy Flyway CLI (`MigrateMain.kt` under `tempo_migrator`) — purely additive migration (`CREATE TABLE` / `CREATE SEQUENCE` / `CREATE INDEX` / RLS policies), 100% safe alongside running V4 instances.
2. Deploy updated `:backend` Cloud Run revision serving `GET /v1/sync/pull` and `POST /v1/sync/push`.
3. **Rollback:** Roll back the Cloud Run revision to the prior image; `V5` tables remain inert and unreferenced by V4 code (no destructive down-migration needed).
