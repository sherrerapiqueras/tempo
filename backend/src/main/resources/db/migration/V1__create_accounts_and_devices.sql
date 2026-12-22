-- V1: Foundational tenant-scoped schema (`accounts`, `devices`) and structural RLS harness.
--
-- Schema conventions (Tempo Backend #286):
--   - UUID primary keys on all entity tables
--   - TIMESTAMPTZ (UTC) on all timestamp columns
--   - Explicit NOT NULL account_id ownership foreign keys on all tenant-owned child tables
--   - ENABLE ROW LEVEL SECURITY + FORCE ROW LEVEL SECURITY on every tenant-owned table
--   - Transaction-local tenant context (`set_config('app.current_account_id', ?, true)`)
--     compatible with Neon PgBouncer transaction pooling
--
-- Synced entity tables (`categories`, `tasks`, `task_sections`, `tombstones`) will be added
-- in a follow-up migration once #31 finalizes the OpenAPI sync contract.

-- Returns the active transaction-scoped account UUID, or NULL when unset/cleared.
-- NULLIF(..., '') handles PostgreSQL's behavior where a transaction-local GUC reverts
-- to an empty string '' on subsequent transactions sharing a pooled connection.
CREATE OR REPLACE FUNCTION app_current_account_id() RETURNS UUID
LANGUAGE sql
STABLE
AS $$
    SELECT NULLIF(current_setting('app.current_account_id', true), '')::UUID
$$;

CREATE TABLE accounts (
    id UUID PRIMARY KEY,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE devices (
    id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE CASCADE,
    refresh_token_hash TEXT NOT NULL CHECK (length(trim(refresh_token_hash)) > 0),
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_devices_account_id ON devices (account_id);

-- Defense-in-depth multi-tenancy: structural PostgreSQL Row-Level Security.
ALTER TABLE accounts ENABLE ROW LEVEL SECURITY;
ALTER TABLE accounts FORCE ROW LEVEL SECURITY;

CREATE POLICY accounts_account_isolation
    ON accounts
    FOR ALL
    USING (id = app_current_account_id())
    WITH CHECK (id = app_current_account_id());

ALTER TABLE devices ENABLE ROW LEVEL SECURITY;
ALTER TABLE devices FORCE ROW LEVEL SECURITY;

CREATE POLICY devices_account_isolation
    ON devices
    FOR ALL
    USING (account_id = app_current_account_id())
    WITH CHECK (account_id = app_current_account_id());

-- Least-privilege runtime grants for `tempo_app` (NOBYPASSRLS).
-- Never grant DDL, table ownership, TRUNCATE, or access to `flyway_schema_history`.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tempo_app') THEN
        GRANT USAGE ON SCHEMA public TO tempo_app;
        GRANT EXECUTE ON FUNCTION app_current_account_id() TO tempo_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE accounts, devices TO tempo_app;
    END IF;
END
$$;
