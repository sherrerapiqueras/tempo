-- V5: 2.0 shared-list sync schema, membership-based RLS, tombstones, scope removals,
-- push idempotency cache, and 180-day purge watermark (#296).
--
-- Expand-only migration (safe alongside running V4 instances).
-- Enforces structural multi-tenancy via ENABLE + FORCE ROW LEVEL SECURITY backed by
-- `category_memberships` and transaction-local `public.app_current_account_id()`.
-- Compatible with Neon PgBouncer transaction pooling (`is_local = true`, `xid8`).

CREATE SEQUENCE sync_change_seq AS BIGINT START WITH 1 INCREMENT BY 1;

-- Tenant-membership authorization root for shared categories.
-- Zero cross-reference back to sync_categories ensures RLS policies never recurse.
CREATE TABLE category_memberships (
    category_uid UUID NOT NULL CHECK (category_uid <> '00000000-0000-4000-8000-000000000001'::uuid),
    account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE CASCADE,
    role TEXT NOT NULL CHECK (role IN ('OWNER', 'EDITOR', 'VIEWER')),
    joined_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    joined_txid xid8 NOT NULL,
    joined_seq BIGINT NOT NULL,
    PRIMARY KEY (account_id, category_uid)
);

CREATE INDEX idx_category_memberships_category_uid
    ON category_memberships (category_uid);
CREATE INDEX idx_category_memberships_account_joined
    ON category_memberships (account_id, joined_txid, joined_seq);

CREATE TABLE sync_categories (
    uid UUID PRIMARY KEY CHECK (uid <> '00000000-0000-4000-8000-000000000001'::uuid),
    name TEXT NOT NULL CHECK (length(btrim(name)) > 0 AND length(name) <= 200),
    color TEXT NULL CHECK (color IS NULL OR length(color) <= 64),
    icon TEXT NULL CHECK (icon IS NULL OR length(icon) <= 64),
    sections_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    rank TEXT NOT NULL CHECK (length(rank) BETWEEN 1 AND 128 AND rank ~ '^[!-~]+$'),
    created_at_ms BIGINT NOT NULL,
    updated_at_ms BIGINT NOT NULL,
    version BIGINT NOT NULL CHECK (version >= 1),
    field_meta JSONB NOT NULL,
    change_txid xid8 NOT NULL,
    change_seq BIGINT NOT NULL
);

CREATE INDEX idx_sync_categories_change
    ON sync_categories (change_txid, change_seq);

CREATE TABLE sync_task_sections (
    uid UUID PRIMARY KEY,
    category_uid UUID NOT NULL CHECK (category_uid <> '00000000-0000-4000-8000-000000000001'::uuid),
    name TEXT NOT NULL CHECK (length(btrim(name)) > 0 AND length(name) <= 200),
    rank TEXT NOT NULL CHECK (length(rank) BETWEEN 1 AND 128 AND rank ~ '^[!-~]+$'),
    created_at_ms BIGINT NOT NULL,
    updated_at_ms BIGINT NOT NULL,
    version BIGINT NOT NULL CHECK (version >= 1),
    field_meta JSONB NOT NULL,
    change_txid xid8 NOT NULL,
    change_seq BIGINT NOT NULL
);

CREATE INDEX idx_sync_task_sections_category_uid
    ON sync_task_sections (category_uid);
CREATE INDEX idx_sync_task_sections_change
    ON sync_task_sections (change_txid, change_seq);

CREATE TABLE sync_tasks (
    uid UUID PRIMARY KEY,
    category_uid UUID NOT NULL CHECK (category_uid <> '00000000-0000-4000-8000-000000000001'::uuid),
    section_uid UUID NULL,
    parent_task_uid UUID NULL,
    title TEXT NOT NULL CHECK (length(btrim(title)) > 0 AND length(title) <= 500),
    description TEXT NOT NULL CHECK (length(description) <= 10000),
    is_completed BOOLEAN NOT NULL,
    completed_at TEXT NULL,
    priority TEXT NULL CHECK (priority IS NULL OR priority IN ('HIGH', 'MEDIUM', 'LOW')),
    reminder_date TEXT NULL,
    periodicity TEXT NULL CHECK (
        periodicity IS NULL OR periodicity IN ('HOURLY', 'DAILY', 'WEEKLY', 'MONTHLY', 'YEARLY')
    ),
    periodicity_interval INTEGER NOT NULL DEFAULT 1 CHECK (periodicity_interval >= 1),
    repeat_days JSONB NULL,
    month_day_option TEXT NULL CHECK (
        month_day_option IS NULL OR month_day_option IN ('SAME_DAY', 'FIRST_DAY', 'LAST_DAY')
    ),
    periodicity_end_date TEXT NULL,
    rank TEXT NOT NULL CHECK (length(rank) BETWEEN 1 AND 128 AND rank ~ '^[!-~]+$'),
    next_instance_uid UUID NULL,
    spawn_epoch INTEGER NOT NULL DEFAULT 0 CHECK (spawn_epoch >= 0),
    created_at_ms BIGINT NOT NULL,
    updated_at_ms BIGINT NOT NULL,
    version BIGINT NOT NULL CHECK (version >= 1),
    field_meta JSONB NOT NULL,
    change_txid xid8 NOT NULL,
    change_seq BIGINT NOT NULL
);

CREATE INDEX idx_sync_tasks_category_uid
    ON sync_tasks (category_uid);
CREATE INDEX idx_sync_tasks_category_section
    ON sync_tasks (category_uid, section_uid);
CREATE INDEX idx_sync_tasks_parent_task_uid
    ON sync_tasks (parent_task_uid);
CREATE INDEX idx_sync_tasks_next_instance_uid
    ON sync_tasks (next_instance_uid);
CREATE INDEX idx_sync_tasks_change
    ON sync_tasks (change_txid, change_seq);

CREATE TABLE sync_tombstones (
    uid UUID NOT NULL,
    entity_type TEXT NOT NULL CHECK (entity_type IN ('CATEGORY', 'TASK_SECTION', 'TASK')),
    category_uid UUID NOT NULL CHECK (category_uid <> '00000000-0000-4000-8000-000000000001'::uuid),
    version BIGINT NOT NULL CHECK (version >= 1),
    deleted_at_ms BIGINT NOT NULL,
    purged_after TIMESTAMPTZ NOT NULL,
    change_txid xid8 NOT NULL,
    change_seq BIGINT NOT NULL,
    PRIMARY KEY (uid, entity_type)
);

CREATE INDEX idx_sync_tombstones_category_change
    ON sync_tombstones (category_uid, change_txid, change_seq);
CREATE INDEX idx_sync_tombstones_change
    ON sync_tombstones (change_txid, change_seq);
CREATE INDEX idx_sync_tombstones_deleted_at_ms
    ON sync_tombstones (deleted_at_ms);
CREATE INDEX idx_sync_tombstones_purged_after
    ON sync_tombstones (purged_after);

-- Per-category removal events emitted when a task moves between two shared categories so
-- source-only members delete their local copy without creating a global delete-wins tombstone.
CREATE TABLE sync_scope_removals (
    category_uid UUID NOT NULL CHECK (category_uid <> '00000000-0000-4000-8000-000000000001'::uuid),
    uid UUID NOT NULL,
    entity_type TEXT NOT NULL CHECK (entity_type IN ('TASK_SECTION', 'TASK')),
    version BIGINT NOT NULL CHECK (version >= 1),
    removed_at_ms BIGINT NOT NULL,
    change_txid xid8 NOT NULL,
    change_seq BIGINT NOT NULL,
    PRIMARY KEY (category_uid, uid, entity_type)
);

CREATE INDEX idx_sync_scope_removals_category_change
    ON sync_scope_removals (category_uid, change_txid, change_seq);
CREATE INDEX idx_sync_scope_removals_change
    ON sync_scope_removals (change_txid, change_seq);
CREATE INDEX idx_sync_scope_removals_removed_at_ms
    ON sync_scope_removals (removed_at_ms);

-- Account-scoped 7-day idempotency cache for POST /v1/sync/push retries.
CREATE TABLE sync_push_idempotency (
    account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE CASCADE,
    idempotency_key UUID NOT NULL,
    request_hash TEXT NOT NULL CHECK (length(request_hash) = 64),
    response_json JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (account_id, idempotency_key)
);

CREATE INDEX idx_sync_push_idempotency_expires_at
    ON sync_push_idempotency (expires_at);

-- Single-row server-side tombstone purge floor (read-only to tempo_app).
CREATE TABLE sync_purge_watermark (
    id SMALLINT PRIMARY KEY CHECK (id = 1),
    min_valid_txid xid8 NOT NULL DEFAULT '0'::xid8,
    min_valid_at TIMESTAMPTZ NOT NULL DEFAULT TIMESTAMPTZ '1970-01-01T00:00:00Z',
    tombstone_retention_days INTEGER NOT NULL DEFAULT 180 CHECK (tombstone_retention_days >= 1)
);

INSERT INTO sync_purge_watermark (id) VALUES (1);

-- -------------------------------------------------------------------------
-- Structural Row-Level Security (ENABLE + FORCE)
-- -------------------------------------------------------------------------

ALTER TABLE category_memberships ENABLE ROW LEVEL SECURITY;
ALTER TABLE category_memberships FORCE ROW LEVEL SECURITY;

CREATE POLICY category_memberships_account_isolation
    ON category_memberships
    FOR ALL
    USING (account_id = public.app_current_account_id())
    WITH CHECK (account_id = public.app_current_account_id());

ALTER TABLE sync_categories ENABLE ROW LEVEL SECURITY;
ALTER TABLE sync_categories FORCE ROW LEVEL SECURITY;

CREATE POLICY sync_categories_member_select
    ON sync_categories
    FOR SELECT
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_categories.uid
              AND m.account_id = public.app_current_account_id()
        )
    );

CREATE POLICY sync_categories_owner_insert
    ON sync_categories
    FOR INSERT
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_categories.uid
              AND m.account_id = public.app_current_account_id()
              AND m.role = 'OWNER'
        )
    );

CREATE POLICY sync_categories_owner_update
    ON sync_categories
    FOR UPDATE
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_categories.uid
              AND m.account_id = public.app_current_account_id()
              AND m.role = 'OWNER'
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_categories.uid
              AND m.account_id = public.app_current_account_id()
              AND m.role = 'OWNER'
        )
    );

CREATE POLICY sync_categories_owner_delete
    ON sync_categories
    FOR DELETE
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_categories.uid
              AND m.account_id = public.app_current_account_id()
              AND m.role = 'OWNER'
        )
    );

ALTER TABLE sync_task_sections ENABLE ROW LEVEL SECURITY;
ALTER TABLE sync_task_sections FORCE ROW LEVEL SECURITY;

CREATE POLICY sync_task_sections_member_select
    ON sync_task_sections
    FOR SELECT
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_task_sections.category_uid
              AND m.account_id = public.app_current_account_id()
        )
    );

CREATE POLICY sync_task_sections_writer_insert
    ON sync_task_sections
    FOR INSERT
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_task_sections.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
        )
    );

CREATE POLICY sync_task_sections_writer_update
    ON sync_task_sections
    FOR UPDATE
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_task_sections.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_task_sections.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
        )
    );

CREATE POLICY sync_task_sections_writer_delete
    ON sync_task_sections
    FOR DELETE
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_task_sections.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
        )
    );

ALTER TABLE sync_tasks ENABLE ROW LEVEL SECURITY;
ALTER TABLE sync_tasks FORCE ROW LEVEL SECURITY;

CREATE POLICY sync_tasks_member_select
    ON sync_tasks
    FOR SELECT
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_tasks.category_uid
              AND m.account_id = public.app_current_account_id()
        )
    );

CREATE POLICY sync_tasks_writer_insert
    ON sync_tasks
    FOR INSERT
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_tasks.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
        )
    );

CREATE POLICY sync_tasks_writer_update
    ON sync_tasks
    FOR UPDATE
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_tasks.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_tasks.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
        )
    );

CREATE POLICY sync_tasks_writer_delete
    ON sync_tasks
    FOR DELETE
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_tasks.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
        )
    );

ALTER TABLE sync_tombstones ENABLE ROW LEVEL SECURITY;
ALTER TABLE sync_tombstones FORCE ROW LEVEL SECURITY;

CREATE POLICY sync_tombstones_member_select
    ON sync_tombstones
    FOR SELECT
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_tombstones.category_uid
              AND m.account_id = public.app_current_account_id()
        )
    );

CREATE POLICY sync_tombstones_writer_insert
    ON sync_tombstones
    FOR INSERT
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_tombstones.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
              AND (sync_tombstones.entity_type <> 'CATEGORY' OR m.role = 'OWNER')
        )
    );

CREATE POLICY sync_tombstones_writer_update
    ON sync_tombstones
    FOR UPDATE
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_tombstones.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
              AND (sync_tombstones.entity_type <> 'CATEGORY' OR m.role = 'OWNER')
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_tombstones.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
              AND (sync_tombstones.entity_type <> 'CATEGORY' OR m.role = 'OWNER')
        )
    );

CREATE POLICY sync_tombstones_writer_delete
    ON sync_tombstones
    FOR DELETE
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_tombstones.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
              AND (sync_tombstones.entity_type <> 'CATEGORY' OR m.role = 'OWNER')
        )
    );

ALTER TABLE sync_scope_removals ENABLE ROW LEVEL SECURITY;
ALTER TABLE sync_scope_removals FORCE ROW LEVEL SECURITY;

CREATE POLICY sync_scope_removals_member_select
    ON sync_scope_removals
    FOR SELECT
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_scope_removals.category_uid
              AND m.account_id = public.app_current_account_id()
        )
    );

CREATE POLICY sync_scope_removals_writer_insert
    ON sync_scope_removals
    FOR INSERT
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_scope_removals.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
        )
    );

CREATE POLICY sync_scope_removals_writer_update
    ON sync_scope_removals
    FOR UPDATE
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_scope_removals.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
        )
    )
    WITH CHECK (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_scope_removals.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
        )
    );

CREATE POLICY sync_scope_removals_writer_delete
    ON sync_scope_removals
    FOR DELETE
    USING (
        EXISTS (
            SELECT 1 FROM public.category_memberships m
            WHERE m.category_uid = sync_scope_removals.category_uid
              AND m.account_id = public.app_current_account_id()
              AND m.role IN ('OWNER', 'EDITOR')
        )
    );

ALTER TABLE sync_push_idempotency ENABLE ROW LEVEL SECURITY;
ALTER TABLE sync_push_idempotency FORCE ROW LEVEL SECURITY;

CREATE POLICY sync_push_idempotency_account_isolation
    ON sync_push_idempotency
    FOR ALL
    USING (account_id = public.app_current_account_id())
    WITH CHECK (account_id = public.app_current_account_id());

-- Least-privilege runtime grants for `tempo_app` (NOBYPASSRLS).
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tempo_app') THEN
        GRANT USAGE, SELECT ON SEQUENCE sync_change_seq TO tempo_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE
            category_memberships,
            sync_categories,
            sync_task_sections,
            sync_tasks,
            sync_tombstones,
            sync_scope_removals,
            sync_push_idempotency
        TO tempo_app;
        GRANT SELECT ON TABLE sync_purge_watermark TO tempo_app;
    END IF;
END
$$;
