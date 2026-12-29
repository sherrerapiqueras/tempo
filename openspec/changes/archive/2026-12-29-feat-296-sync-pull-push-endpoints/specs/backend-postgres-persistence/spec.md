# Spec Delta

## ADDED Requirements

### Requirement: Shared-list sync schema and membership-based Row-Level Security
Flyway migration `V5__create_sync_tables.sql` SHALL create the 2.0 sync persistence tables (`category_memberships`, `sync_categories`, `sync_task_sections`, `sync_tasks`, `sync_tombstones`, `sync_scope_removals`, `sync_push_idempotency`, `sync_purge_watermark`) and sequence `sync_change_seq`. Every tenant-scoped or shared table SHALL enable and force PostgreSQL Row-Level Security with least-privilege `tempo_app` grants so cross-account reads and writes remain structurally blocked.

#### Scenario: Empty database migrates cleanly through V5
- **WHEN** Flyway applies migrations `V1` through `V5` under `tempo_migrator` on PostgreSQL 17
- **THEN** all sync tables, indexes, `sync_change_seq`, `sync_purge_watermark` initial row, `ENABLE` + `FORCE ROW LEVEL SECURITY` policies, and least-privilege `tempo_app` grants are created cleanly

#### Scenario: Membership-backed RLS blocks non-members and viewer writes
- **WHEN** Account A owns a shared category where Account B is a `VIEWER` and Account C is not a member, and unqualified SQL runs under `tempo_app`
- **THEN** Account C observes zero rows and cannot write; Account B observes rows but PostgreSQL rejects `INSERT`/`UPDATE`/`DELETE` attempts; Account A reads and writes its own shared rows normally

#### Scenario: Account-scoped idempotency cache isolates accounts
- **WHEN** Account A records a push idempotency entry and Account B runs unqualified `SELECT`/`UPDATE`/`DELETE` on `sync_push_idempotency` under `tempo_app`
- **THEN** Account B observes and affects zero rows belonging to Account A, and unauthenticated transactions without `app.current_account_id` observe zero rows across all sync tables
