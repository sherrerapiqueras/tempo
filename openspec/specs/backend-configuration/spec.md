# backend-configuration Specification

## Purpose

Defines typed environment-driven configuration loading, fail-fast multi-error startup validation, environment-gated defaults, and secret redaction for the `:backend` service.

## Requirements

### Requirement: Typed environment configuration with fail-fast validation
The `:backend` service SHALL load its runtime configuration through a pure-Kotlin `AppConfig.fromEnv(env: Map<String, String>)` parser that validates every supported environment key up front and collects all missing or invalid keys into a single startup exception before the HTTP server binds.

#### Scenario: Collecting multiple invalid and missing configuration keys in one error
- **WHEN** `AppConfig.fromEnv` is called with `TEMPO_ENV=production`, a missing `DATABASE_URL`, `PORT=99999`, `LOG_FORMAT=XML`, and `READINESS_TIMEOUT_MS=0`
- **THEN** `AppConfig.fromEnv` throws an `AppConfigException` whose error list and message report every invalid or missing key (`DATABASE_URL`, `PORT`, `LOG_FORMAT`, `READINESS_TIMEOUT_MS`) in one failure

#### Scenario: Rejecting unknown TEMPO_ENV values
- **WHEN** `AppConfig.fromEnv` is called with `TEMPO_ENV=qa`
- **THEN** `AppConfig.fromEnv` fails fast with an `AppConfigException` reporting `TEMPO_ENV` as invalid while still reporting any other invalid explicit keys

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

### Requirement: Invite link and Android App Links configuration
The configuration parser SHALL parse and fail-fast validate `INVITE_BASE_URL`, `ANDROID_APP_LINKS_PACKAGE`, `ANDROID_APP_LINKS_SHA256_FINGERPRINTS`, and `ANDROID_APP_LINKS_DEBUG_SHA256_FINGERPRINTS`, requiring HTTPS without userinfo, query strings, or fragments for `INVITE_BASE_URL` outside `LOCAL`, and exposing non-sensitive summary metadata in `AppConfig.toSafeSummary()`.

#### Scenario: Default invite base URL and App Links package per environment
- **WHEN** `AppConfig.fromEnv` is called without invite or App Links variables
- **THEN** `LOCAL` defaults `inviteBaseUrl` to `http://localhost:8080`, `TESTING` and `PRODUCTION` default `inviteBaseUrl` to `https://tempo.mandrecode.com`, `androidAppLinksPackage` defaults to `com.mandrecode.tempo`, and both fingerprint lists default to empty

#### Scenario: Invalid INVITE_BASE_URL fails fast outside local
- **WHEN** `AppConfig.fromEnv` is called in `TESTING` or `PRODUCTION` with `INVITE_BASE_URL=http://example.com`, a query string, a fragment, or embedded userinfo
- **THEN** `AppConfig.fromEnv` fails fast with an `AppConfigException` reporting `INVITE_BASE_URL` as invalid

#### Scenario: Invalid SHA-256 fingerprint format fails fast
- **WHEN** `ANDROID_APP_LINKS_SHA256_FINGERPRINTS` or `ANDROID_APP_LINKS_DEBUG_SHA256_FINGERPRINTS` contains an entry that is not a colon-delimited 32-byte uppercase or lowercase hex SHA-256 fingerprint
- **THEN** `AppConfig.fromEnv` fails fast with an `AppConfigException` naming the offending environment variable

#### Scenario: Safe summary exposes invite configuration without raw secret values
- **WHEN** `AppConfig.toSafeSummary()` is called
- **THEN** it includes `inviteBaseUrl`, `androidAppLinksPackage`, and fingerprint counts while keeping all secrets redacted
