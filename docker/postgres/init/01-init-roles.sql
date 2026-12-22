-- Local development initialization script executed by postgres:17-alpine on first boot.
-- Creates the restricted runtime application role (`tempo_app`) alongside the privileged
-- `tempo_migrator` role created via POSTGRES_USER.
--
-- Security invariants:
--   - NOSUPERUSER, NOCREATEDB, NOCREATEROLE, NOINHERIT, NOREPLICATION, NOBYPASSRLS
--   - Never owns application tables and never receives DDL or flyway_schema_history grants
--   - Table-level SELECT/INSERT/UPDATE/DELETE grants are applied explicitly by Flyway migrations

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tempo_app') THEN
        CREATE ROLE tempo_app
            LOGIN
            NOSUPERUSER
            NOCREATEDB
            NOCREATEROLE
            NOINHERIT
            NOREPLICATION
            NOBYPASSRLS
            PASSWORD 'tempo_app_dev';
    END IF;

    EXECUTE format('GRANT CONNECT ON DATABASE %I TO tempo_app', current_database());
END
$$;

REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO tempo_app;
