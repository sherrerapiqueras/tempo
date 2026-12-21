## MODIFIED Requirements

### Requirement: HTTP server startup and JSON serialization
The backend service SHALL validate typed environment configuration (`AppConfig.fromEnv`) before binding its HTTP server, install request correlation (`CallId`), structured call logging (`CallLogging`), JSON content negotiation (`ContentNegotiation`), and RFC 9457 error handling (`StatusPages`), and serve unauthenticated health endpoints at `GET /health/live` and `GET /health/ready`.

#### Scenario: Liveness endpoint returns serialized JSON
- **WHEN** an HTTP client sends `GET /health/live` to the running service
- **THEN** the service responds with status `200 OK`, `Content-Type` matching `application/json`, an `X-Request-Id` header, and a JSON object containing `"status": "ok"`

#### Scenario: Local process startup on configured port
- **WHEN** the service is started via `./gradlew :backend:run` with default development configuration or overridden `PORT`
- **THEN** `AppConfig.fromEnv` validates the environment, binds the HTTP server to the configured port, and answers `GET /health/live` and `GET /health/ready` until shut down

### Requirement: Backend conventions documentation
The repository SHALL document the `:backend` modular-monolith package layout, cross-feature boundary rule, dependency wiring convention, testing stack, build/verification commands, environment configuration keys, structured logging and privacy rules, health probe routes, and RFC 9457 error code catalog in `docs/agents/BACKEND.md`.

#### Scenario: Maintainer looks up backend architecture and commands
- **WHEN** a contributor or agent reads `docs/agents/BACKEND.md`
- **THEN** it specifies the exact package tree under `backend/src/main/kotlin/com/mandrecode/tempo/backend/`, the cross-feature service-interface boundary rule, manual constructor wiring, typed configuration keys, logging/privacy guardrails, `/health/live` and `/health/ready` behavior, the RFC 9457 `ErrorCode` catalog, JUnit Jupiter test conventions, and the exact `:backend` Gradle verification commands
