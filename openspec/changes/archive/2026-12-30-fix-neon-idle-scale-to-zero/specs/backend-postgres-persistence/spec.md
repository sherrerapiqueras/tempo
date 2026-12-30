# Spec Delta

## ADDED Requirements

### Requirement: Scale-to-zero compatible runtime connection pool defaults
The `:backend` runtime PostgreSQL connection pool SHALL default to draining idle connections to zero (`minimumIdle = 0`), disabling periodic connection keepalive pings (`keepaliveTime = 0`), closing idle connections promptly (`idleTimeout = 60s`), and initializing lazily without opening a database connection at service startup (`initializationFailTimeout = -1`) so serverless PostgreSQL compute can auto-suspend during inactivity.

#### Scenario: Service startup does not open an eager database connection
- **WHEN** the `:backend` runtime initializes its PostgreSQL connection pool with default settings and no database query has been executed yet
- **THEN** the pool completes initialization without establishing a network connection to PostgreSQL, allowing liveness-only cold starts (`GET /health/live`) to avoid waking a suspended database

#### Scenario: Idle connections drain cleanly without keepalive pings
- **WHEN** the runtime pool is configured with default settings and traffic ceases after serving database requests
- **THEN** periodic keepalive validation queries are disabled (`keepaliveTime = 0`), `minimumIdle` is `0`, and idle connections are eligible for eviction after `60s` (`idleTimeout = 60_000 ms`) so PostgreSQL auto-suspend is not blocked

#### Scenario: Invalid pool timing parameters are rejected
- **WHEN** a caller constructs database configuration with a negative `keepaliveTimeMs` or a non-positive `idleTimeoutMs`
- **THEN** configuration validation fails fast with `IllegalArgumentException`
