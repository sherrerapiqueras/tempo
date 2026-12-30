-- V6: Category ownership, membership management, unshare purge, account-deletion
-- transfer/purge/anonymization, and account-merge role reconciliation (#298).
--
-- Defense-in-depth multi-tenancy:
--   - Partial unique index enforces at most one OWNER per shared category.
--   - Cross-account operations are encapsulated in narrow SECURITY DEFINER helpers
--     pinned to `SET search_path = pg_catalog, public, pg_temp`, requiring a valid
--     `public.app_current_account_id()` (ERRCODE 42501 otherwise), serializing
--     category mutations via transaction-local advisory locks, and revoking EXECUTE
--     from PUBLIC (granted solely to `tempo_app`).
--   - Seeded Inbox (`00000000-0000-4000-8000-000000000001`) is structurally rejected.

CREATE UNIQUE INDEX uq_category_memberships_single_owner
    ON category_memberships (category_uid)
    WHERE role = 'OWNER';

-- Atomically claims OWNER for a category if unowned and not tombstoned.
-- Returns: 'INBOX_FORBIDDEN' | 'ALREADY_OWNER' | 'OWNED_BY_OTHER' | 'TOMBSTONED' | 'CLAIMED'.
CREATE OR REPLACE FUNCTION claim_category_owner_if_unowned(
    p_category_uid UUID,
    p_joined_at TIMESTAMPTZ
) RETURNS TEXT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
    v_caller UUID := public.app_current_account_id();
    v_existing_role TEXT;
BEGIN
    IF v_caller IS NULL THEN
        RAISE EXCEPTION 'Active account context is required'
            USING ERRCODE = '42501';
    END IF;

    IF p_category_uid IS NULL OR p_joined_at IS NULL THEN
        RAISE EXCEPTION 'category_uid and joined_at must not be null'
            USING ERRCODE = '22004';
    END IF;

    IF p_category_uid = '00000000-0000-4000-8000-000000000001'::uuid THEN
        RETURN 'INBOX_FORBIDDEN';
    END IF;

    PERFORM pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(p_category_uid::text, 0));

    SELECT role
    INTO v_existing_role
    FROM public.category_memberships
    WHERE category_uid = p_category_uid
      AND account_id = v_caller;

    IF v_existing_role = 'OWNER' THEN
        RETURN 'ALREADY_OWNER';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.category_memberships
        WHERE category_uid = p_category_uid
    ) THEN
        RETURN 'OWNED_BY_OTHER';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.sync_tombstones
        WHERE uid = p_category_uid
          AND entity_type = 'CATEGORY'
    ) THEN
        RETURN 'TOMBSTONED';
    END IF;

    INSERT INTO public.category_memberships (
        category_uid,
        account_id,
        role,
        joined_at,
        joined_txid,
        joined_seq
    ) VALUES (
        p_category_uid,
        v_caller,
        'OWNER',
        p_joined_at,
        pg_catalog.pg_current_xact_id(),
        pg_catalog.nextval('public.sync_change_seq')
    );

    RETURN 'CLAIMED';
END
$$;

-- Lists all members of a shared category visible to any current member.
CREATE OR REPLACE FUNCTION list_category_members(
    p_category_uid UUID
) RETURNS TABLE (
    account_id UUID,
    role TEXT,
    joined_at TIMESTAMPTZ
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
    v_caller UUID := public.app_current_account_id();
BEGIN
    IF v_caller IS NULL THEN
        RAISE EXCEPTION 'Active account context is required'
            USING ERRCODE = '42501';
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM public.category_memberships m
        WHERE m.category_uid = p_category_uid
          AND m.account_id = v_caller
    ) OR NOT EXISTS (
        SELECT 1
        FROM public.sync_categories c
        WHERE c.uid = p_category_uid
    ) THEN
        RAISE EXCEPTION 'Shared category not found for caller'
            USING ERRCODE = 'P0002';
    END IF;

    RETURN QUERY
    SELECT m.account_id, m.role, m.joined_at
    FROM public.category_memberships m
    WHERE m.category_uid = p_category_uid
    ORDER BY
        CASE m.role
            WHEN 'OWNER' THEN 0
            WHEN 'EDITOR' THEN 1
            ELSE 2
        END,
        m.joined_at ASC,
        m.account_id ASC;
END
$$;

-- Owner-only role update between EDITOR and VIEWER.
-- Returns status: 'UPDATED' | 'NOT_FOUND' | 'FORBIDDEN' | 'TARGET_NOT_FOUND' | 'CANNOT_MODIFY_OWNER'.
CREATE OR REPLACE FUNCTION update_category_member_role(
    p_category_uid UUID,
    p_target_account_id UUID,
    p_new_role TEXT
) RETURNS TABLE (
    status TEXT,
    account_id UUID,
    role TEXT,
    joined_at TIMESTAMPTZ
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
    v_caller UUID := public.app_current_account_id();
    v_caller_role TEXT;
    v_target_role TEXT;
    v_target_joined_at TIMESTAMPTZ;
BEGIN
    IF v_caller IS NULL THEN
        RAISE EXCEPTION 'Active account context is required'
            USING ERRCODE = '42501';
    END IF;

    IF p_new_role IS NULL OR p_new_role NOT IN ('EDITOR', 'VIEWER') THEN
        RAISE EXCEPTION 'Role must be EDITOR or VIEWER'
            USING ERRCODE = '22023';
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
        RETURN QUERY SELECT 'NOT_FOUND'::text, NULL::uuid, NULL::text, NULL::timestamptz;
        RETURN;
    END IF;

    IF v_caller_role <> 'OWNER' THEN
        RETURN QUERY SELECT 'FORBIDDEN'::text, NULL::uuid, NULL::text, NULL::timestamptz;
        RETURN;
    END IF;

    SELECT m.role, m.joined_at
    INTO v_target_role, v_target_joined_at
    FROM public.category_memberships m
    WHERE m.category_uid = p_category_uid
      AND m.account_id = p_target_account_id;

    IF v_target_role IS NULL THEN
        RETURN QUERY SELECT 'TARGET_NOT_FOUND'::text, NULL::uuid, NULL::text, NULL::timestamptz;
        RETURN;
    END IF;

    IF v_target_role = 'OWNER' THEN
        RETURN QUERY SELECT 'CANNOT_MODIFY_OWNER'::text, NULL::uuid, NULL::text, NULL::timestamptz;
        RETURN;
    END IF;

    UPDATE public.category_memberships m
    SET role = p_new_role
    WHERE m.category_uid = p_category_uid
      AND m.account_id = p_target_account_id;

    RETURN QUERY SELECT 'UPDATED'::text, p_target_account_id, p_new_role, v_target_joined_at;
END
$$;

-- Owner-only member removal.
-- Returns: 'REMOVED' | 'NOT_FOUND' | 'FORBIDDEN' | 'TARGET_NOT_FOUND' | 'CANNOT_REMOVE_OWNER'.
CREATE OR REPLACE FUNCTION remove_category_member(
    p_category_uid UUID,
    p_target_account_id UUID
) RETURNS TEXT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
    v_caller UUID := public.app_current_account_id();
    v_caller_role TEXT;
    v_target_role TEXT;
BEGIN
    IF v_caller IS NULL THEN
        RAISE EXCEPTION 'Active account context is required'
            USING ERRCODE = '42501';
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

    SELECT m.role
    INTO v_target_role
    FROM public.category_memberships m
    WHERE m.category_uid = p_category_uid
      AND m.account_id = p_target_account_id;

    IF v_target_role IS NULL THEN
        RETURN 'TARGET_NOT_FOUND';
    END IF;

    IF v_target_role = 'OWNER' OR p_target_account_id = v_caller THEN
        RETURN 'CANNOT_REMOVE_OWNER';
    END IF;

    DELETE FROM public.category_memberships
    WHERE category_uid = p_category_uid
      AND account_id = p_target_account_id;

    RETURN 'REMOVED';
END
$$;

-- Non-owner voluntary leave.
-- Returns: 'LEFT' | 'NOT_FOUND' | 'OWNER_CANNOT_LEAVE'.
CREATE OR REPLACE FUNCTION leave_shared_category(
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

    IF v_caller_role = 'OWNER' THEN
        RETURN 'OWNER_CANNOT_LEAVE';
    END IF;

    DELETE FROM public.category_memberships
    WHERE category_uid = p_category_uid
      AND account_id = v_caller;

    RETURN 'LEFT';
END
$$;

-- Owner-only unshare: purges all server rows, tombstones, scope removals, and memberships.
-- Returns: 'UNSHARED' | 'NOT_FOUND' | 'FORBIDDEN'.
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

    DELETE FROM public.sync_tasks WHERE category_uid = p_category_uid;
    DELETE FROM public.sync_task_sections WHERE category_uid = p_category_uid;
    DELETE FROM public.sync_tombstones WHERE category_uid = p_category_uid;
    DELETE FROM public.sync_scope_removals WHERE category_uid = p_category_uid;
    DELETE FROM public.sync_categories WHERE uid = p_category_uid;
    DELETE FROM public.category_memberships WHERE category_uid = p_category_uid;

    RETURN 'UNSHARED';
END
$$;

-- Replaces exact matches of `p_old_actor_id` inside `field_meta.<field>.a` with `p_new_actor_id`.
CREATE OR REPLACE FUNCTION replace_field_meta_actor(
    p_field_meta JSONB,
    p_old_actor_id TEXT,
    p_new_actor_id TEXT
) RETURNS JSONB
LANGUAGE sql
IMMUTABLE
AS $$
    SELECT COALESCE(
        (
            SELECT pg_catalog.jsonb_object_agg(
                entry.key,
                CASE
                    WHEN entry.value->>'a' = p_old_actor_id
                        THEN pg_catalog.jsonb_set(
                            entry.value,
                            '{a}',
                            pg_catalog.to_jsonb(p_new_actor_id),
                            false
                        )
                    ELSE entry.value
                END
            )
            FROM pg_catalog.jsonb_each(p_field_meta) AS entry
        ),
        '{}'::jsonb
    )
$$;

-- Replaces exact matches of `p_actor_id` inside `field_meta.<field>.a` with "".
CREATE OR REPLACE FUNCTION anonymize_field_meta_actor(
    p_field_meta JSONB,
    p_actor_id TEXT
) RETURNS JSONB
LANGUAGE sql
IMMUTABLE
AS $$
    SELECT public.replace_field_meta_actor(p_field_meta, p_actor_id, '')
$$;

-- Cleans up all shared categories for the active account being hard-deleted:
--   - Owned with other members: transfers ownership to earliest-joined remaining member & anonymizes actorId.
--   - Owned with no other members: hard-deletes all category rows & metadata.
--   - Non-owner member: anonymizes actorId and deletes membership row.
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
                DELETE FROM public.sync_tasks WHERE category_uid = v_membership.category_uid;
                DELETE FROM public.sync_task_sections WHERE category_uid = v_membership.category_uid;
                DELETE FROM public.sync_tombstones WHERE category_uid = v_membership.category_uid;
                DELETE FROM public.sync_scope_removals WHERE category_uid = v_membership.category_uid;
                DELETE FROM public.sync_categories WHERE uid = v_membership.category_uid;
                DELETE FROM public.category_memberships WHERE category_uid = v_membership.category_uid;
            ELSE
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

-- Reconciles category memberships during a confirmed account merge, preserving the
-- highest-privilege role (OWNER > EDITOR > VIEWER) when both accounts share a category.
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

REVOKE ALL ON FUNCTION public.claim_category_owner_if_unowned(UUID, TIMESTAMPTZ) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.list_category_members(UUID) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.update_category_member_role(UUID, UUID, TEXT) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.remove_category_member(UUID, UUID) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.leave_shared_category(UUID) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.unshare_category_purge(UUID) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.replace_field_meta_actor(JSONB, TEXT, TEXT) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.anonymize_field_meta_actor(JSONB, TEXT) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.cleanup_shared_categories_for_deleting_account() FROM PUBLIC;
REVOKE ALL ON FUNCTION public.merge_category_memberships(UUID, UUID) FROM PUBLIC;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tempo_app') THEN
        GRANT EXECUTE ON FUNCTION public.claim_category_owner_if_unowned(UUID, TIMESTAMPTZ) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.list_category_members(UUID) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.update_category_member_role(UUID, UUID, TEXT) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.remove_category_member(UUID, UUID) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.leave_shared_category(UUID) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.unshare_category_purge(UUID) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.replace_field_meta_actor(JSONB, TEXT, TEXT) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.anonymize_field_meta_actor(JSONB, TEXT) TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.cleanup_shared_categories_for_deleting_account() TO tempo_app;
        GRANT EXECUTE ON FUNCTION public.merge_category_memberships(UUID, UUID) TO tempo_app;
    END IF;
END
$$;
