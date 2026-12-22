## MODIFIED Requirements

### Requirement: Environment-aware defaults and strict non-local requirements
The configuration parser SHALL support `AppEnvironment` values `LOCAL`, `TESTING`, and `PRODUCTION` parsed case-insensitively from `TEMPO_ENV` (defaulting fail-safe to `PRODUCTION` when `TEMPO_ENV` is unset or blank), apply local defaults only in `LOCAL`, and require explicit non-blank `DATABASE_URL`, `AUTH_JWT_SECRET`, and `AUTH_TOKEN_PEPPER` (with optional `AUTH_JWT_PREVIOUS_SECRET`) in `TESTING` and `PRODUCTION` (including when `TEMPO_ENV` is unset).

#### Scenario: Local defaults when optional keys are omitted
- **WHEN** `AppConfig.fromEnv` is called with `TEMPO_ENV=local`
- **THEN** it succeeds with `environment = LOCAL`, `port = 8080`, `logFormat = PRETTY`, `readinessTimeoutMs = 2000`, a non-blank local `databaseUrl` default, and non-blank local development defaults for `authJwtSecret` and `authTokenPepper` (with `authJwtPreviousSecret = null`)

#### Scenario: Testing and production defaults and mandatory DATABASE_URL
- **WHEN** `AppConfig.fromEnv` is called with `TEMPO_ENV=testing`, `TEMPO_ENV=production`, or unset `TEMPO_ENV` and a valid non-blank `DATABASE_URL`, `AUTH_JWT_SECRET`, and `AUTH_TOKEN_PEPPER`
- **THEN** it succeeds with `logFormat = JSON` by default, `port = 8080`, `readinessTimeoutMs = 2000`, and the configured `databaseUrl` and auth secrets (accepting an optional `AUTH_JWT_PREVIOUS_SECRET`)

#### Scenario: Testing, production, or unset TEMPO_ENV fails without DATABASE_URL
- **WHEN** `AppConfig.fromEnv` is called with `TEMPO_ENV=testing`, `TEMPO_ENV=production`, or unset `TEMPO_ENV` and `DATABASE_URL` is missing or blank
- **THEN** `AppConfig.fromEnv` fails with an `AppConfigException` reporting `DATABASE_URL` as required

#### Scenario: Testing, production, or unset TEMPO_ENV fails without auth secrets
- **WHEN** `AppConfig.fromEnv` is called with `TEMPO_ENV=testing`, `TEMPO_ENV=production`, or unset `TEMPO_ENV` and `AUTH_JWT_SECRET` or `AUTH_TOKEN_PEPPER` is missing or blank
- **THEN** `AppConfig.fromEnv` fails with an `AppConfigException` reporting every missing required auth key in one failure

### Requirement: Secret redaction in string representations and summaries
Sensitive configuration values (`DATABASE_URL`, `AUTH_JWT_SECRET`, `AUTH_JWT_PREVIOUS_SECRET`, and `AUTH_TOKEN_PEPPER`) SHALL be wrapped in a redacting secret type and redacted in both `AppConfig.toString()` and `AppConfig.toSafeSummary()` so secrets never appear in logs or startup error messages.

#### Scenario: Secret value never appears in toString or toSafeSummary
- **WHEN** `AppConfig.toString()`, `AppConfig.toSafeSummary()`, or `config.databaseUrl.toString()` is invoked for a config containing a secret `DATABASE_URL`
- **THEN** the returned strings contain the redaction marker and do not contain any substring of the secret credentials or connection URL

#### Scenario: Auth secrets never appear in toString or toSafeSummary
- **WHEN** `AppConfig.toString()`, `AppConfig.toSafeSummary()`, or `.toString()` on `authJwtSecret`, `authJwtPreviousSecret`, or `authTokenPepper` is invoked
- **THEN** the returned strings contain the redaction marker and do not contain any substring of the secret values
