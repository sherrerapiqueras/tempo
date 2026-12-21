# backend-configuration Specification

## Purpose

Defines typed environment-driven configuration loading, fail-fast multi-error startup validation, environment-gated defaults, and secret redaction for the `:backend` service.

## ADDED Requirements

### Requirement: Typed environment configuration with fail-fast validation
The `:backend` service SHALL load its runtime configuration through a pure-Kotlin `AppConfig.fromEnv(env: Map<String, String>)` parser that validates every supported environment key up front and collects all missing or invalid keys into a single startup exception before the HTTP server binds.

#### Scenario: Collecting multiple invalid and missing configuration keys in one error
- **WHEN** `AppConfig.fromEnv` is called with `TEMPO_ENV=production`, a missing `DATABASE_URL`, `PORT=99999`, `LOG_FORMAT=XML`, and `READINESS_TIMEOUT_MS=0`
- **THEN** `AppConfig.fromEnv` throws an `AppConfigException` whose error list and message report every invalid or missing key (`DATABASE_URL`, `PORT`, `LOG_FORMAT`, `READINESS_TIMEOUT_MS`) in one failure

#### Scenario: Rejecting unknown TEMPO_ENV values
- **WHEN** `AppConfig.fromEnv` is called with `TEMPO_ENV=qa`
- **THEN** `AppConfig.fromEnv` fails fast with an `AppConfigException` reporting `TEMPO_ENV` as invalid while still reporting any other invalid explicit keys

### Requirement: Environment-aware defaults and strict non-development requirements
The configuration parser SHALL support `AppEnvironment` values `DEVELOPMENT`, `STAGING`, and `PRODUCTION` parsed case-insensitively from `TEMPO_ENV` (defaulting to `DEVELOPMENT` only when `TEMPO_ENV` is unset or blank), apply local defaults only in `DEVELOPMENT`, and require an explicit non-blank `DATABASE_URL` in `STAGING` and `PRODUCTION`.

#### Scenario: Development defaults when optional keys are omitted
- **WHEN** `AppConfig.fromEnv` is called with an empty map or `TEMPO_ENV=development`
- **THEN** it succeeds with `environment = DEVELOPMENT`, `port = 8080`, `logFormat = PRETTY`, `readinessTimeoutMs = 2000`, and a non-blank local development `databaseUrl` default

#### Scenario: Staging and production defaults and mandatory DATABASE_URL
- **WHEN** `AppConfig.fromEnv` is called with `TEMPO_ENV=staging` or `TEMPO_ENV=production` and a valid non-blank `DATABASE_URL`
- **THEN** it succeeds with `logFormat = JSON` by default, `port = 8080`, `readinessTimeoutMs = 2000`, and the configured `databaseUrl`

#### Scenario: Staging or production fails without DATABASE_URL
- **WHEN** `AppConfig.fromEnv` is called with `TEMPO_ENV=staging` or `TEMPO_ENV=production` and `DATABASE_URL` is missing or blank
- **THEN** `AppConfig.fromEnv` fails with an `AppConfigException` reporting `DATABASE_URL` as required

### Requirement: Secret redaction in string representations and summaries
Sensitive configuration values such as `DATABASE_URL` SHALL be wrapped in a redacting secret type and redacted in both `AppConfig.toString()` and `AppConfig.toSafeSummary()` so secrets never appear in logs or startup error messages.

#### Scenario: Secret value never appears in toString or toSafeSummary
- **WHEN** `AppConfig.toString()`, `AppConfig.toSafeSummary()`, or `config.databaseUrl.toString()` is invoked for a config containing a secret `DATABASE_URL`
- **THEN** the returned strings contain the redaction marker and do not contain any substring of the secret credentials or connection URL
