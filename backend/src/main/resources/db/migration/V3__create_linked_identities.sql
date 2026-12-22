-- V3: Zero-PII linked identities table and narrow SECURITY DEFINER helpers (#292).
--
-- Privacy invariant:
--   Stores ONLY the opaque verified (provider, provider_subject) pair — zero email addresses,
--   names, avatar URLs, or other profile metadata.
--
-- Defense-in-depth multi-tenancy:
--   - ENABLE ROW LEVEL SECURITY + FORCE ROW LEVEL SECURITY scoped to app_current_account_id()
--   - Least-privilege DML grants to `tempo_app` (NOBYPASSRLS)
--   - Cross-account lookup and merge encapsulated in narrow SECURITY DEFINER functions owned by
--     the migrating role (`tempo_migrator`), pinned to `SET search_path = public`, with EXECUTE
--     revoked from PUBLIC and granted only to `tempo_app`.

CREATE TABLE linked_identities (
    id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE CASCADE,
    provider TEXT NOT NULL CHECK (provider IN ('google', 'apple')),
    provider_subject TEXT NOT NULL CHECK (length(trim(provider_subject)) > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (provider, provider_subject),
    UNIQUE (account_id, provider)
);

CREATE INDEX idx_linked_identities_account_id ON linked_identities (account_id);

ALTER TABLE linked_identities ENABLE ROW LEVEL SECURITY;
ALTER TABLE linked_identities FORCE ROW LEVEL SECURITY;

CREATE POLICY linked_identities_account_isolation
    ON linked_identities
    FOR ALL
    USING (account_id = app_current_account_id())
    WITH CHECK (account_id = app_current_account_id());

-- Resolves the single owning account_id for a verified (provider, provider_subject) pair without
-- exposing unrestricted cross-account reads on linked_identities to `tempo_app`.
CREATE OR REPLACE FUNCTION resolve_account_by_linked_identity(
    p_provider TEXT,
    p_subject TEXT
) RETURNS UUID
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT account_id
    FROM linked_identities
    WHERE provider = p_provider
      AND provider_subject = p_subject
    LIMIT 1
$$;

-- Atomically moves devices and non-conflicting linked_identities from source to target, then
-- deletes the source account (cascading any remaining source-owned rows).
CREATE OR REPLACE FUNCTION merge_account_core(
    p_source_account_id UUID,
    p_target_account_id UUID
) RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    IF p_source_account_id IS NULL OR p_target_account_id IS NULL THEN
        RAISE EXCEPTION 'Source and target account IDs must not be null'
            USING ERRCODE = '22004';
    END IF;

    IF p_source_account_id = p_target_account_id THEN
        RAISE EXCEPTION 'Cannot merge an account into itself'
            USING ERRCODE = '22023';
    END IF;

    -- Lock both accounts in deterministic UUID order to prevent deadlocks under concurrent merges.
    PERFORM 1
    FROM accounts
    WHERE id IN (p_source_account_id, p_target_account_id)
    ORDER BY id
    FOR UPDATE;

    IF NOT EXISTS (SELECT 1 FROM accounts WHERE id = p_source_account_id)
       OR NOT EXISTS (SELECT 1 FROM accounts WHERE id = p_target_account_id) THEN
        RAISE EXCEPTION 'Source or target account not found'
            USING ERRCODE = 'P0002';
    END IF;

    UPDATE devices
    SET account_id = p_target_account_id,
        updated_at = NOW()
    WHERE account_id = p_source_account_id;

    UPDATE linked_identities li
    SET account_id = p_target_account_id
    WHERE li.account_id = p_source_account_id
      AND NOT EXISTS (
          SELECT 1
          FROM linked_identities existing
          WHERE existing.account_id = p_target_account_id
            AND existing.provider = li.provider
      );

    DELETE FROM accounts
    WHERE id = p_source_account_id;
END
$$;

REVOKE ALL ON FUNCTION resolve_account_by_linked_identity(TEXT, TEXT) FROM PUBLIC;
REVOKE ALL ON FUNCTION merge_account_core(UUID, UUID) FROM PUBLIC;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tempo_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE linked_identities TO tempo_app;
        GRANT EXECUTE ON FUNCTION resolve_account_by_linked_identity(TEXT, TEXT) TO tempo_app;
        GRANT EXECUTE ON FUNCTION merge_account_core(UUID, UUID) TO tempo_app;
    END IF;
END
$$;
