## MODIFIED Requirements

### Requirement: Migration-managed foundational PostgreSQL schema
The `:backend` module SHALL manage its PostgreSQL schema exclusively through versioned Flyway SQL migrations stored under `backend/src/main/resources/db/migration/`, using `UUID` primary keys, `TIMESTAMPTZ` timestamp columns, and explicit `NOT NULL` ownership foreign keys (`account_id`) on tenant-owned tables, including `accounts`, `devices` (with refresh-token rotation columns), `linked_identities`, and narrow `SECURITY DEFINER` account-resolution and merge helpers owned by `tempo_migrator`.

#### Scenario: Applying migrations to an empty PostgreSQL database
- **WHEN** Flyway migrations run against an empty PostgreSQL 17 database using the privileged migration role (`tempo_migrator`)
- **THEN** `V1` creates `accounts`, `devices`, `devices(account_id)` index, `app_current_account_id()`, and least-privilege grants for `tempo_app`, `V2__add_device_token_rotation.sql` adds nullable `previous_refresh_token_hash TEXT` and `previous_refresh_token_expires_at TIMESTAMPTZ` columns to `devices`, and `V3__create_linked_identities.sql` creates `linked_identities` with `ENABLE` + `FORCE ROW LEVEL SECURITY`, `UNIQUE (provider, provider_subject)`, `UNIQUE (account_id, provider)`, DML grants to `tempo_app`, and narrow `SECURITY DEFINER` functions `resolve_account_by_linked_identity` and `merge_account_core` with `SET search_path = public`

#### Scenario: Re-running migrations on an already-migrated database
- **WHEN** Flyway migrations run again against an already-migrated database
- **THEN** migration validation succeeds with zero pending migrations applied and existing rows remain intact
