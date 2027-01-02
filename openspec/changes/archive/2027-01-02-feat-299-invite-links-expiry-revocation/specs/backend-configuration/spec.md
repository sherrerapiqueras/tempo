## ADDED Requirements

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
