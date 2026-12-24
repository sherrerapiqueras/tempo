-- V2: Add refresh-token rotation grace-window columns to `devices` (#290).
--
-- Expand-only migration (safe with running V1 instances):
--   - previous_refresh_token_hash: HMAC-SHA256 digest of the prior refresh token during the
--     5-minute mobile network-drop grace window (NULL on freshly registered devices).
--   - previous_refresh_token_expires_at: UTC timestamp after which reuse of
--     previous_refresh_token_hash is treated as token replay and revokes the device row.
--
-- Both columns inherit the existing `devices_account_isolation` RLS policy and `tempo_app`
-- column-agnostic SELECT/INSERT/UPDATE/DELETE grants from V1.

ALTER TABLE devices
    ADD COLUMN previous_refresh_token_hash TEXT NULL
        CHECK (previous_refresh_token_hash IS NULL OR length(trim(previous_refresh_token_hash)) > 0),
    ADD COLUMN previous_refresh_token_expires_at TIMESTAMPTZ NULL;
