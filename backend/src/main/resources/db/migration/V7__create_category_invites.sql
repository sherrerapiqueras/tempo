-- V7: Category invite links with expiry, optional use limits, immediate revocation,
-- owner-only RLS, narrow SECURITY DEFINER helpers, and V6 purge/lifecycle updates (#299).
--
-- Expand-only migration (safe alongside running V6 instances).
-- Defense-in-depth multi-tenancy:
--   - Raw bearer tokens are never stored; only 64-char lowercase hex HMAC-SHA256 digests are kept.
--   - `ENABLE` + `FORCE ROW LEVEL SECURITY` restricts direct `category_invites` access to OWNER.
--   - Cross-account preview and redeem run through narrow SECURITY DEFINER helpers pinned to
--     `SET search_path = pg_catalog, public, pg_temp`, advisory-locked on `category_uid` (same
--     key as V6), revoked from PUBLIC, and granted solely to `tempo_app`.
--   - Seeded Inbox (`00000000-0000-4000-8000-000000000001`) is structurally rejected.

CREATE TABLE category_invites (
    id UUID PRIMARY KEY,
    category_uid UUID NOT NULL CHECK (category_uid <> '00000000-0000-4000-8000-000000000001'::uuid),
    token_hash TEXT NOT NULL UNIQUE CHECK (length(token_hash) = 64 AND token_hash ~ '^[0-9a-f]{64}$'),
    role TEXT NOT NULL CHECK (role IN ('EDITOR', 'VIEWER')),
    created_by UUID NULL REFERENCES accounts (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL,
    max_uses INTEGER NULL CHECK (max_uses IS NULL OR max_uses BETWEEN 1 AND 1000),
    use_count INTEGER NOT NULL DEFAULT 0 CHECK (use_count >= 0),
    revoked_at TIMESTAMPTZ NULL,
    CHECK (expires_at > created_at),
    CHECK (max_uses IS NULL OR use_count <= max_uses)
);

CREATE INDEX idx_category_invites_category_active
    ON category_invites (category_uid, created_at DESC, id ASC)
    WHERE revoked_at IS NULL;

ALTER TABLE category_invites ENABLE ROW LEVEL SECURITY;
ALTER TABLE category_invites FORCE ROW LEVEL SECURITY;

CREATE POLICY category_invites_owner_policy
    ON category_invites
    FOR ALL
    USING (
        EXISTS (
            SELECT 1
            FROM public.category_memberships m
            WHERE m.category_uid = category_invites.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role = 'OWNER'
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1
            FROM public.category_memberships m
            WHERE m.category_uid = category_invites.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role = 'OWNER'
        )
    );

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tempo_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON category_invites TO tempo_app;
    END IF;
END
$$;

-- Owner-only invite creation.
-- Returns: 'CREATED' | 'INBOX_FORBIDDEN' | 'NOT_FOUND' | 'FORBIDDEN'.
CREATE OR REPLACE FUNCTION create_category_invite(
    p_invite_id UUID,
    p_category_uid UUID,
    p_token_hash TEXT,
    p_role TEXT,
    p_created_at TIMESTAMPTZ,
    p_expires_at TIMESTAMPTZ,
    p_max_uses INTEGER
) RETURNS TEXT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
    v_caller UUID := public.app_current_account_id();
    v_caller_role TEXT;
BEGIN
    IF v_caller IS NULL THEN
        RAISE EXCEPTION 'Active account context is required'
            USING ERRCODE = '42501';
    END IF;

    IF p_invite_id IS NULL
        OR p_category_uid IS NULL
        OR p_token_hash IS NULL
        OR p_role IS NULL
        OR p_created_at IS NULL
        OR p_expires_at IS NULL
    THEN
        RAISE EXCEPTION 'Required invite parameters must not be null'
            USING ERRCODE = '22004';
    END IF;

    IF p_category_uid = '00000000-0000-4000-8000-000000000001'::uuid THEN
        RETURN 'INBOX_FORBIDDEN';
    END IF;

    PERFORM pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(p_category_uid::text, 0));

    SELECT m.role
    INTO v_caller_role
    FROM public.category_memberships m
    WHERE m.category_uid = p_category_uid
      AND m.account_id = v_caller;

    IF v_caller_role IS NULL OR NOT EXISTS (
        SELECT 1
        FROM public.sync_categories c
        WHERE c.uid = p_category_uid
    ) THEN
        RETURN 'NOT_FOUND';
    END IF;

    IF v_caller_role <> 'OWNER' THEN
        RETURN 'FORBIDDEN';
    END IF;

    INSERT INTO public.category_invites (
        id,
        category_uid,
        token_hash,
        role,
        created_by,
        created_at,
        expires_at,
        max_uses,
        use_count,
        revoked_at
    ) VALUES (
        p_invite_id,
        p_category_uid,
        p_token_hash,
        p_role,
        v_caller,
        p_created_at,
        p_expires_at,
        p_max_uses,
        0,
        NULL
    );

    RETURN 'CREATED';
END
$$;

-- Owner-only active invite listing (never exposes token_hash).
CREATE OR REPLACE FUNCTION list_category_invites(
    p_category_uid UUID,
    p_now TIMESTAMPTZ
) RETURNS TABLE (
    invite_id UUID,
    category_uid UUID,
    role TEXT,
    created_at TIMESTAMPTZ,
    expires_at TIMESTAMPTZ,
    max_uses INTEGER,
    use_count INTEGER
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
    v_caller UUID := public.app_current_account_id();
    v_caller_role TEXT;
BEGIN
    IF v_caller IS NULL THEN
        RAISE EXCEPTION 'Active account context is required'
            USING ERRCODE = '42501';
    END IF;

    IF p_category_uid IS NULL OR p_now IS NULL THEN
        RAISE EXCEPTION 'category_uid and now must not be null'
            USING ERRCODE = '22004';
    END IF;

    SELECT m.role
    INTO v_caller_role
    FROM public.category_memberships m
    WHERE m.category_uid = p_category_uid
      AND m.account_id = v_caller;

    IF v_caller_role IS NULL OR NOT EXISTS (
        SELECT 1
        FROM public.sync_categories c
        WHERE c.uid = p_category_uid
    ) THEN
        RAISE EXCEPTION 'Shared category not found for caller'
            USING ERRCODE = 'P0002';
    END IF;

    IF v_caller_role <> 'OWNER' THEN
        RAISE EXCEPTION 'Only category owner can list invites'
            USING ERRCODE = '42501';
    END IF;

    RETURN QUERY
    SELECT
        i.id,
        i.category_uid,
        i.role,
        i.created_at,
        i.expires_at,
        i.max_uses,
        i.use_count
    FROM public.category_invites i
    WHERE i.category_uid = p_category_uid
      AND i.revoked_at IS NULL
      AND i.expires_at > p_now
      AND (i.max_uses IS NULL OR i.use_count < i.max_uses)
    ORDER BY i.created_at DESC, i.id ASC;
END
$$;

-- Owner-only immediate invite revocation.
-- Returns: 'REVOKED' | 'NOT_FOUND' | 'FORBIDDEN' | 'INVITE_NOT_FOUND'.
CREATE OR REPLACE FUNCTION revoke_category_invite(
    p_category_uid UUID,
    p_invite_id UUID,
    p_now TIMESTAMPTZ
) RETURNS TEXT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
    v_caller UUID := public.app_current_account_id();
    v_caller_role TEXT;
BEGIN
    IF v_caller IS NULL THEN
        RAISE EXCEPTION 'Active account context is required'
            USING ERRCODE = '42501';
    END IF;

    IF p_category_uid IS NULL OR p_invite_id IS NULL OR p_now IS NULL THEN
        RAISE EXCEPTION 'category_uid, invite_id, and now must not be null'
            USING ERRCODE = '22004';
    END IF;

    PERFORM pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(p_category_uid::text, 0));

    SELECT m.role
    INTO v_caller_role
    FROM public.category_memberships m
    WHERE m.category_uid = p_category_uid
      AND m.account_id = v_caller;

    IF v_caller_role IS NULL OR NOT EXISTS (
        SELECT 1
        FROM public.sync_categories c
        WHERE c.uid = p_category_uid
    ) THEN
        RETURN 'NOT_FOUND';
    END IF;

    IF v_caller_role <> 'OWNER' THEN
        RETURN 'FORBIDDEN';
    END IF;

    UPDATE public.category_invites
    SET revoked_at = p_now
    WHERE id = p_invite_id
      AND category_uid = p_category_uid
      AND revoked_at IS NULL;

    IF NOT FOUND THEN
        RETURN 'INVITE_NOT_FOUND';
    END IF;

    RETURN 'REVOKED';
END
$$;

-- Unauthenticated anti-enumeration preview returning display metadata only.
-- Intentionally executes without app_current_account_id() inside inSystemTransaction.
CREATE OR REPLACE FUNCTION preview_category_invite(
    p_token_hash TEXT,
    p_now TIMESTAMPTZ
) RETURNS TABLE (
    category_name TEXT,
    category_color TEXT,
    category_icon TEXT,
    role TEXT,
    expires_at TIMESTAMPTZ
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
    SELECT
        c.name,
        c.color,
        c.icon,
        i.role,
        i.expires_at
    FROM public.category_invites i
    INNER JOIN public.sync_categories c ON c.uid = i.category_uid
    WHERE i.token_hash = p_token_hash
      AND i.revoked_at IS NULL
      AND i.expires_at > p_now
      AND (i.max_uses IS NULL OR i.use_count < i.max_uses)
    LIMIT 1
$$;

-- Authenticated atomic invite redemption.
-- Validates active invite + live category BEFORE membership conflict check so inactive tokens
-- always return INVALID_OR_INACTIVE (404) uniformly.
CREATE OR REPLACE FUNCTION redeem_category_invite(
    p_token_hash TEXT,
    p_now TIMESTAMPTZ
) RETURNS TABLE (
    status TEXT,
    category_uid UUID,
    category_name TEXT,
    role TEXT,
    joined_at TIMESTAMPTZ
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
    v_caller UUID := public.app_current_account_id();
    v_category_uid UUID;
    v_invite_id UUID;
    v_invite_role TEXT;
    v_expires_at TIMESTAMPTZ;
    v_max_uses INTEGER;
    v_use_count INTEGER;
    v_revoked_at TIMESTAMPTZ;
    v_category_name TEXT;
BEGIN
    IF v_caller IS NULL THEN
        RAISE EXCEPTION 'Active account context is required'
            USING ERRCODE = '42501';
    END IF;

    IF p_token_hash IS NULL OR p_now IS NULL THEN
        RAISE EXCEPTION 'token_hash and now must not be null'
            USING ERRCODE = '22004';
    END IF;

    SELECT i.category_uid
    INTO v_category_uid
    FROM public.category_invites i
    WHERE i.token_hash = p_token_hash;

    IF v_category_uid IS NULL THEN
        RETURN QUERY SELECT 'INVALID_OR_INACTIVE'::text, NULL::uuid, NULL::text, NULL::text, NULL::timestamptz;
        RETURN;
    END IF;

    PERFORM pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(v_category_uid::text, 0));

    -- Re-read invite and live category under lock to serialize concurrent redeem/revoke/unshare/delete.
    SELECT
        i.id,
        i.role,
        i.expires_at,
        i.max_uses,
        i.use_count,
        i.revoked_at,
        c.name
    INTO
        v_invite_id,
        v_invite_role,
        v_expires_at,
        v_max_uses,
        v_use_count,
        v_revoked_at,
        v_category_name
    FROM public.category_invites i
    INNER JOIN public.sync_categories c ON c.uid = i.category_uid
    WHERE i.token_hash = p_token_hash;

    IF NOT FOUND
        OR v_revoked_at IS NOT NULL
        OR v_expires_at <= p_now
        OR (v_max_uses IS NOT NULL AND v_use_count >= v_max_uses)
    THEN
        RETURN QUERY SELECT 'INVALID_OR_INACTIVE'::text, NULL::uuid, NULL::text, NULL::text, NULL::timestamptz;
        RETURN;
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.category_memberships m
        WHERE m.category_uid = v_category_uid
          AND m.account_id = v_caller
    ) THEN
        RETURN QUERY SELECT 'ALREADY_MEMBER'::text, NULL::uuid, NULL::text, NULL::text, NULL::timestamptz;
        RETURN;
    END IF;

    UPDATE public.category_invites
    SET use_count = use_count + 1
    WHERE id = v_invite_id;

    INSERT INTO public.category_memberships (
        category_uid,
        account_id,
        role,
        joined_at,
        joined_txid,
        joined_seq
    ) VALUES (
        v_category_uid,
        v_caller,
        v_invite_role,
        p_now,
        pg_catalog.pg_current_xact_id(),
        pg_catalog.nextval('public.sync_change_seq')
    );

    RETURN QUERY SELECT 'REDEEMED'::text, v_category_uid, v_category_name, v_invite_role, p_now;
END
$$;

-- Update V6 unshare_category_purge to also remove all category_invites for the unshared category.
CREATE OR REPLACE FUNCTION unshare_category_purge(
    p_category_uid UUID
) RETURNS TEXT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
    v_caller UUID := public.app_current_account_id();
    v_caller_role TEXT;
BEGIN
    IF v_caller IS NULL THEN
        RAISE EXCEPTION 'Active account context is required'
            USING ERRCODE = '42501';
    END IF;

    IF p_category_uid IS NULL THEN
        RAISE EXCEPTION 'category_uid must not be null'
            USING ERRCODE = '22004';
    END IF;

    PERFORM pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(p_category_uid::text, 0));

    SELECT m.role
    INTO v_caller_role
    FROM public.category_memberships m
    WHERE m.category_uid = p_category_uid
      AND m.account_id = v_caller;

    IF v_caller_role IS NULL OR NOT EXISTS (
        SELECT 1
        FROM public.sync_categories c
        WHERE c.uid = p_category_uid
    ) THEN
        RETURN 'NOT_FOUND';
    END IF;

    IF v_caller_role <> 'OWNER' THEN
        RETURN 'FORBIDDEN';
    END IF;

    DELETE FROM public.category_invites WHERE category_uid = p_category_uid;
    DELETE FROM public.sync_tasks WHERE category_uid = p_category_uid;
    DELETE FROM public.sync_task_sections WHERE category_uid = p_category_uid;
    DELETE FROM public.sync_tombstones WHERE category_uid = p_category_uid;
    DELETE FROM public.sync_scope_removals WHERE category_uid = p_category_uid;
    DELETE FROM public.sync_categories WHERE uid = p_category_uid;
    DELETE FROM public.category_memberships WHERE category_uid = p_category_uid;

    RETURN 'UNSHARED';
END
$$;

-- Update V6 cleanup_shared_categories_for_deleting_account to purge category_invites on sole-member
-- deletion and immediately revoke active invites created by the departing owner on transfer.
CREATE OR REPLACE FUNCTION cleanup_shared_categories_for_deleting_account()
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
    v_caller UUID := public.app_current_account_id();
    v_caller_text TEXT;
    v_membership RECORD;
    v_current_role TEXT;
    v_successor UUID;
BEGIN
    IF v_caller IS NULL THEN
        RAISE EXCEPTION 'Active account context is required'
            USING ERRCODE = '42501';
    END IF;

    v_caller_text := v_caller::text;

    FOR v_membership IN
        SELECT category_uid
        FROM public.category_memberships
        WHERE account_id = v_caller
        ORDER BY category_uid ASC
    LOOP
        PERFORM pg_catalog.pg_advisory_xact_lock(
            pg_catalog.hashtextextended(v_membership.category_uid::text, 0)
        );

        -- Re-read role after acquiring the category lock to avoid acting on stale pre-lock state.
        SELECT m.role
        INTO v_current_role
        FROM public.category_memberships m
        WHERE m.category_uid = v_membership.category_uid
          AND m.account_id = v_caller;

        IF v_current_role IS NULL THEN
            CONTINUE;
        END IF;

        IF v_current_role = 'OWNER' THEN
            SELECT m.account_id
            INTO v_successor
            FROM public.category_memberships m
            WHERE m.category_uid = v_membership.category_uid
              AND m.account_id <> v_caller
            ORDER BY m.joined_at ASC, m.account_id ASC
            LIMIT 1;

            IF v_successor IS NULL THEN
                DELETE FROM public.category_invites WHERE category_uid = v_membership.category_uid;
                DELETE FROM public.sync_tasks WHERE category_uid = v_membership.category_uid;
                DELETE FROM public.sync_task_sections WHERE category_uid = v_membership.category_uid;
                DELETE FROM public.sync_tombstones WHERE category_uid = v_membership.category_uid;
                DELETE FROM public.sync_scope_removals WHERE category_uid = v_membership.category_uid;
                DELETE FROM public.sync_categories WHERE uid = v_membership.category_uid;
                DELETE FROM public.category_memberships WHERE category_uid = v_membership.category_uid;
            ELSE
                -- Revoke all active invites on the category before transferring ownership.
                UPDATE public.category_invites
                SET revoked_at = NOW()
                WHERE category_uid = v_membership.category_uid
                  AND revoked_at IS NULL;

                -- Delete departing OWNER before promoting successor to satisfy uq_category_memberships_single_owner.
                DELETE FROM public.category_memberships
                WHERE category_uid = v_membership.category_uid
                  AND account_id = v_caller;

                UPDATE public.category_memberships
                SET role = 'OWNER'
                WHERE category_uid = v_membership.category_uid
                  AND account_id = v_successor;

                UPDATE public.sync_categories
                SET field_meta = public.anonymize_field_meta_actor(field_meta, v_caller_text)
                WHERE uid = v_membership.category_uid;

                UPDATE public.sync_task_sections
                SET field_meta = public.anonymize_field_meta_actor(field_meta, v_caller_text)
                WHERE category_uid = v_membership.category_uid;

                UPDATE public.sync_tasks
                SET field_meta = public.anonymize_field_meta_actor(field_meta, v_caller_text)
                WHERE category_uid = v_membership.category_uid;
            END IF;
        ELSE
            UPDATE public.sync_categories
            SET field_meta = public.anonymize_field_meta_actor(field_meta, v_caller_text)
            WHERE uid = v_membership.category_uid;

            UPDATE public.sync_task_sections
            SET field_meta = public.anonymize_field_meta_actor(field_meta, v_caller_text)
            WHERE category_uid = v_membership.category_uid;

            UPDATE public.sync_tasks
            SET field_meta = public.anonymize_field_meta_actor(field_meta, v_caller_text)
            WHERE category_uid = v_membership.category_uid;

            DELETE FROM public.category_memberships
            WHERE category_uid = v_membership.category_uid
              AND account_id = v_caller;
        END IF;
    END LOOP;
END
$$;

-- Update V6 merge_category_memberships so category_invites.created_by is rewritten from source
-- to target account (preventing ON DELETE SET NULL orphaning when source account is removed).
CREATE OR REPLACE FUNCTION merge_category_memberships(
    p_source_account_id UUID,
    p_target_account_id UUID
) RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
    v_membership RECORD;
    v_source_role TEXT;
    v_target_role TEXT;
    v_winning_role TEXT;
    v_source_text TEXT;
    v_target_text TEXT;
BEGIN
    IF p_source_account_id IS NULL OR p_target_account_id IS NULL THEN
        RAISE EXCEPTION 'Source and target account IDs must not be null'
            USING ERRCODE = '22004';
    END IF;

    IF p_source_account_id = p_target_account_id THEN
        RAISE EXCEPTION 'Cannot merge memberships into the same account'
            USING ERRCODE = '22023';
    END IF;

    IF public.app_current_account_id() IS DISTINCT FROM p_source_account_id THEN
        RAISE EXCEPTION 'Caller is not authorized to merge source account memberships'
            USING ERRCODE = '42501';
    END IF;

    v_source_text := p_source_account_id::text;
    v_target_text := p_target_account_id::text;

    FOR v_membership IN
        SELECT category_uid
        FROM public.category_memberships
        WHERE account_id = p_source_account_id
        ORDER BY category_uid ASC
    LOOP
        PERFORM pg_catalog.pg_advisory_xact_lock(
            pg_catalog.hashtextextended(v_membership.category_uid::text, 0)
        );

        -- Re-read source role after acquiring the category lock to avoid stale pre-lock decisions.
        SELECT m.role
        INTO v_source_role
        FROM public.category_memberships m
        WHERE m.category_uid = v_membership.category_uid
          AND m.account_id = p_source_account_id;

        IF v_source_role IS NULL THEN
            CONTINUE;
        END IF;

        SELECT m.role
        INTO v_target_role
        FROM public.category_memberships m
        WHERE m.category_uid = v_membership.category_uid
          AND m.account_id = p_target_account_id;

        IF v_target_role IS NULL THEN
            UPDATE public.category_memberships
            SET account_id = p_target_account_id,
                joined_txid = pg_catalog.pg_current_xact_id(),
                joined_seq = pg_catalog.nextval('public.sync_change_seq')
            WHERE category_uid = v_membership.category_uid
              AND account_id = p_source_account_id;
        ELSE
            v_winning_role := CASE
                WHEN v_source_role = 'OWNER' OR v_target_role = 'OWNER' THEN 'OWNER'
                WHEN v_source_role = 'EDITOR' OR v_target_role = 'EDITOR' THEN 'EDITOR'
                ELSE 'VIEWER'
            END;

            -- Delete source row first so promoting target to OWNER never collides with uq_category_memberships_single_owner.
            DELETE FROM public.category_memberships
            WHERE category_uid = v_membership.category_uid
              AND account_id = p_source_account_id;

            UPDATE public.category_memberships
            SET role = v_winning_role,
                joined_txid = pg_catalog.pg_current_xact_id(),
                joined_seq = pg_catalog.nextval('public.sync_change_seq')
            WHERE category_uid = v_membership.category_uid
              AND account_id = p_target_account_id;
        END IF;

        UPDATE public.category_invites
        SET created_by = p_target_account_id
        WHERE category_uid = v_membership.category_uid
          AND created_by = p_source_account_id;

        -- Rewrite field_meta actorId from the departing source account to the surviving target account.
        UPDATE public.sync_categories
        SET field_meta = public.replace_field_meta_actor(field_meta, v_source_text, v_target_text)
        WHERE uid = v_membership.category_uid;

        UPDATE public.sync_task_sections
        SET field_meta = public.replace_field_meta_actor(field_meta, v_source_text, v_target_text)
        WHERE category_uid = v_membership.category_uid;

        UPDATE public.sync_tasks
        SET field_meta = public.replace_field_meta_actor(field_meta, v_source_text, v_target_text)
        WHERE category_uid = v_membership.category_uid;
    END LOOP;
END
$$;

REVOKE ALL ON FUNCTION public.create_category_invite(UUID, UUID, TEXT, TEXT, TIMESTAMPTZ, TIMESTAMPTZ, INTEGER) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.list_category_invites(UUID, TIMESTAMPTZ) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.revoke_category_invite(UUID, UUID, TIMESTAMPTZ) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.preview_category_invite(TEXT, TIMESTAMPTZ) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.redeem_category_invite(TEXT, TIMESTAMPTZ) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.unshare_category_purge(UUID) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.cleanup_shared_categories_for_deleting_account() FROM PUBLIC;
REVOKE ALL ON FUNCTION public.merge_category_memberships(UUID, UUID) FROM PUBLIC;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tempo_app') THEN
        GRANT EXECUTE ON FUNCTION public.create_category_invite(UUID, UUID, TEXT, TEXT, TIMESTAMPTZ, TIMESTAMPTZ, INTEGER) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.list_category_invites(UUID, TIMESTAMPTZ) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.revoke_category_invite(UUID, UUID, TIMESTAMPTZ) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.preview_category_invite(TEXT, TIMESTAMPTZ) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.redeem_category_invite(TEXT, TIMESTAMPTZ) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.unshare_category_purge(UUID) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.cleanup_shared_categories_for_deleting_account() TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.merge_category_memberships(UUID, UUID) TO tempo_app;
    END IF;
END
$$;
