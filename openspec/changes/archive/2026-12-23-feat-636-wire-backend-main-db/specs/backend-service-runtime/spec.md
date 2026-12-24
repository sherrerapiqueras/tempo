## MODIFIED Requirements

### Requirement: HTTP server startup and JSON serialization
The backend service SHALL validate `AppConfig` and `DatabaseConfig`, initialize PostgreSQL via `DatabaseBootstrap`, bind the HTTP server with `AppDependencies.withDatabase`, install core HTTP plugins (`CallId`, `CallLogging`, `ContentNegotiation`, `StatusPages`), and serve health and live account endpoints.

#### Scenario: Liveness endpoint returns serialized JSON
- **WHEN** an HTTP client sends `GET /health/live` to the running service
- **THEN** the service responds with status `200 OK`, `Content-Type` matching `application/json`, an `X-Request-Id` header, and a JSON object containing `"status": "ok"`

#### Scenario: Local process startup on configured port
- **WHEN** the service is started via `./gradlew :backend:run` with `TEMPO_ENV=local` and default or overridden `PORT`
- **THEN** `AppConfig.fromEnv` and `DatabaseConfig.fromEnv` validate the environment, `DatabaseBootstrap.initialize` initializes the PostgreSQL pool and local-only migrations/seed fixtures, `AppDependencies.withDatabase` wires live account services and `DatabaseHealthCheck`, the server binds to the configured port, and `GET /health/live`, `GET /health/ready`, and account endpoints (`POST /v1/accounts`) are served until shut down

#### Scenario: Startup logs redact secrets
- **WHEN** the live backend runtime initializes from environment variables containing database URLs, passwords, JWT secrets, or token peppers
- **THEN** startup logs emit only `config.toSafeSummary()` and `databaseConfig.toString()`, with zero raw secret values or raw environment dumps

## ADDED Requirements

### Requirement: Idempotent persistence shutdown lifecycle
The live backend runtime SHALL close `DatabaseResources` idempotently across Ktor `ApplicationStopped`, JVM shutdown hook execution, dependency construction failures, and HTTP server startup failures.

#### Scenario: Startup or dependency construction failure closes database pool
- **WHEN** `AppDependencies.withDatabase(...)` throws after `DatabaseBootstrap.initialize` succeeds, or `embeddedServer(...).start(wait = true)` throws during startup
- **THEN** the runtime closes `DatabaseResources` once, unregisters the JVM shutdown hook when applicable, and rethrows the original failure

#### Scenario: Repeated shutdown triggers close database resources at most once
- **WHEN** `close()` is invoked multiple times (for example from `ApplicationStopped`, a JVM shutdown hook, and `finally`) or concurrently from multiple threads
- **THEN** the underlying `DatabaseResources.close()` is executed exactly once
