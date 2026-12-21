-- Development-only deterministic fixture data.
-- Strictly gated by DevSeedLoader to TEMPO_ENV=development; NEVER executed in staging/production.
-- Idempotent: safe to run repeatedly on local startup.

DO $$
DECLARE
    dev_account_alice CONSTANT UUID := '00000000-0000-4000-8000-000000000001';
    dev_account_bob   CONSTANT UUID := '00000000-0000-4000-8000-000000000002';
    dev_device_alice  CONSTANT UUID := '00000000-0000-4000-8000-000000000101';
    dev_device_bob    CONSTANT UUID := '00000000-0000-4000-8000-000000000201';
BEGIN
    PERFORM set_config('app.current_account_id', dev_account_alice::TEXT, true);

    INSERT INTO accounts (id, created_at, updated_at)
    VALUES (dev_account_alice, TIMESTAMPTZ '2026-01-01T00:00:00Z', TIMESTAMPTZ '2026-01-01T00:00:00Z')
    ON CONFLICT (id) DO NOTHING;

    INSERT INTO devices (id, account_id, refresh_token_hash, last_seen_at, created_at, updated_at)
    VALUES (
        dev_device_alice,
        dev_account_alice,
        'dev-seed-hash-alice-primary',
        TIMESTAMPTZ '2026-01-01T00:00:00Z',
        TIMESTAMPTZ '2026-01-01T00:00:00Z',
        TIMESTAMPTZ '2026-01-01T00:00:00Z'
    )
    ON CONFLICT (id) DO NOTHING;

    PERFORM set_config('app.current_account_id', dev_account_bob::TEXT, true);

    INSERT INTO accounts (id, created_at, updated_at)
    VALUES (dev_account_bob, TIMESTAMPTZ '2026-01-01T00:00:00Z', TIMESTAMPTZ '2026-01-01T00:00:00Z')
    ON CONFLICT (id) DO NOTHING;

    INSERT INTO devices (id, account_id, refresh_token_hash, last_seen_at, created_at, updated_at)
    VALUES (
        dev_device_bob,
        dev_account_bob,
        'dev-seed-hash-bob-primary',
        TIMESTAMPTZ '2026-01-01T00:00:00Z',
        TIMESTAMPTZ '2026-01-01T00:00:00Z',
        TIMESTAMPTZ '2026-01-01T00:00:00Z'
    )
    ON CONFLICT (id) DO NOTHING;

    PERFORM set_config('app.current_account_id', '', true);
END
$$;
