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
--     the migrating role (`tempo_migrator`), pinned to `SET search_path = pg_catalog, public, pg_temp`,
--     with schema-qualified object references, TEMPORARY revoked from PUBLIC/tempo_app, and EXECUTE
--     revoked from PUBLIC and granted only to `tempo_app`.
--   - `merge_account_core` additionally enforces `public.app_current_account_id() = p_source_account_id`
--     and re-homes only `p_caller_device_id` while removing dead non-caller source devices.

DO $$
BEGIN
    EXECUTE format('REVOKE TEMPORARY ON DATABASE %I FROM PUBLIC', current_database());
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tempo_app') THEN
        EXECUTE format('REVOKE TEMPORARY ON DATABASE %I FROM tempo_app', current_database());
    END IF;
END
$$;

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
    USING (account_id = public.app_current_account_id())
    WITH CHECK (account_id = public.app_current_account_id());

-- Resolves the single owning account_id for a verified (provider, provider_subject) pair without
-- exposing unrestricted cross-account reads on linked_identities to `tempo_app`.
CREATE OR REPLACE FUNCTION resolve_account_by_linked_identity(
    p_provider TEXT,
    p_subject TEXT
) RETURNS UUID
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
    SELECT account_id
    FROM public.linked_identities
    WHERE provider = p_provider
      AND provider_subject = p_subject
    LIMIT 1
$$;

-- Atomically re-homes only the authorized caller device (clearing prior grace-token state), deletes
-- dead non-caller source devices, moves non-conflicting linked_identities from source to target,
-- and deletes the source account (cascading any remaining source-owned rows).
CREATE OR REPLACE FUNCTION merge_account_core(
    p_source_account_id UUID,
    p_target_account_id UUID,
    p_caller_device_id UUID
) RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
    IF p_source_account_id IS NULL OR p_target_account_id IS NULL OR p_caller_device_id IS NULL THEN
        RAISE EXCEPTION 'Source account, target account, and caller device IDs must not be null'
            USING ERRCODE = '22004';
    END IF;

    IF p_source_account_id = p_target_account_id THEN
        RAISE EXCEPTION 'Cannot merge an account into itself'
            USING ERRCODE = '22023';
    END IF;

    -- Require the active transaction-local tenant context to match the source account so a
    -- compromised query under `tempo_app` cannot arbitrarily merge or delete unrelated accounts.
    IF public.app_current_account_id() IS DISTINCT FROM p_source_account_id THEN
        RAISE EXCEPTION 'Caller is not authorized to merge source account'
            USING ERRCODE = '42501';
    END IF;

    -- Lock both accounts in deterministic UUID order to prevent deadlocks under concurrent merges.
    PERFORM 1
    FROM public.accounts
    WHERE id IN (p_source_account_id, p_target_account_id)
    ORDER BY id
    FOR UPDATE;

    IF NOT EXISTS (SELECT 1 FROM public.accounts WHERE id = p_source_account_id) THEN
        RAISE EXCEPTION 'Source account not found'
            USING ERRCODE = 'P0002';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM public.accounts WHERE id = p_target_account_id) THEN
        RAISE EXCEPTION 'Target account not found'
            USING ERRCODE = 'P0002';
    END IF;

    PERFORM 1
    FROM public.devices
    WHERE id = p_caller_device_id
      AND account_id = p_source_account_id
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Caller device not found for source account'
            USING ERRCODE = 'P0002';
    END IF;

    UPDATE public.devices
    SET account_id = p_target_account_id,
        previous_refresh_token_hash = NULL,
        previous_refresh_token_expires_at = NULL,
        updated_at = NOW()
    WHERE id = p_caller_device_id
      AND account_id = p_source_account_id;

    -- Non-caller source devices hold `tmp_rt_<source>_...` tokens that are dead once the source
    -- account is deleted; remove them explicitly so zero ghost device rows move to the target.
    DELETE FROM public.devices
    WHERE account_id = p_source_account_id
      AND id <> p_caller_device_id;

    UPDATE public.linked_identities li
    SET account_id = p_target_account_id
    WHERE li.account_id = p_source_account_id
      AND NOT EXISTS (
          SELECT 1
          FROM public.linked_identities existing
          WHERE existing.account_id = p_target_account_id
            AND existing.provider = li.provider
      );

    DELETE FROM public.accounts
    WHERE id = p_source_account_id;
END
$$;

REVOKE ALL ON FUNCTION public.resolve_account_by_linked_identity(TEXT, TEXT) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.merge_account_core(UUID, UUID, UUID) FROM PUBLIC;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tempo_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.linked_identities TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.resolve_account_by_linked_identity(TEXT, TEXT) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.merge_account_core(UUID, UUID, UUID) TO tempo_app;
    END IF;
END
$$;
