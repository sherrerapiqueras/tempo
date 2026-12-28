-- V4: Drop redundant single-column index on linked_identities(account_id).
--
-- UNIQUE (account_id, provider) created in V3__create_linked_identities.sql already provides a
-- leftmost-prefix B-tree index covering all account_id lookups and ORDER BY provider queries.

DROP INDEX IF EXISTS idx_linked_identities_account_id;
