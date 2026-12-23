# android-cloud-account Specification

## Purpose

Defines the opt-in Android anonymous cloud account feature, including feature-flag gating, hardware-bound Keystore credential storage excluded from backups, Ktor API client refresh serialization, and local-first account management without automatic sign-in.

## Requirements

### Requirement: Feature-flagged cloud account entry point
Android SHALL gate cloud account initialization and Settings UI behind `FeatureFlag.CLOUD_ACCOUNT` (`activationIssue = 274`, `debug = true`, `release = false`). When disabled, the Settings screen SHALL omit the Cloud Account section and make zero network calls.

#### Scenario: Flag disabled hides UI and prevents network access
- **WHEN** `FeatureFlag.CLOUD_ACCOUNT` is disabled (default in release builds)
- **THEN** the Cloud Account section is not rendered in Settings and no cloud account API request is performed

#### Scenario: Flag enabled exposes Settings Cloud Account section
- **WHEN** `FeatureFlag.CLOUD_ACCOUNT` is enabled (default in debug builds)
- **THEN** Settings renders the Cloud Account section allowing opt-in account creation, viewing registered devices, and revoking a device, with all strings localized across every `values-*/strings.xml` locale

### Requirement: Hardware-bound credential storage excluded from backups
Android SHALL store cloud account credentials (`accountId`, `deviceId`, `accessToken`, `refreshToken`, `expiresAt`) in `tempo_cloud_secret_prefs`, encrypted with AES-256-GCM under alternating Android Keystore aliases, and excluded from Auto Backup and device-to-device transfer in both `backup_rules.xml` and `data_extraction_rules.xml`.

#### Scenario: Round-trip credential save, read, and clear
- **WHEN** credentials are saved via `KeystoreCloudCredentialStore` and later read back
- **THEN** the decrypted credentials match what was stored, rotation replaces the blob atomically under the alternate Keystore alias, and `clear()` deletes both the preferences entries and Keystore aliases

#### Scenario: Corrupted or invalidated Keystore key fails closed
- **WHEN** the stored ciphertext is corrupted or its Android Keystore key has been invalidated
- **THEN** reading credentials returns `null` without crashing the app

#### Scenario: Cloud secret prefs excluded from backup and transfer
- **WHEN** Android Auto Backup or device-to-device transfer rules are evaluated
- **THEN** `tempo_cloud_secret_prefs.xml` is excluded from legacy Auto Backup, cloud backup, and device transfer

### Requirement: Opt-in API client with configurable base URL and Mutex-serialized refresh
Android SHALL communicate with the backend via Ktor Client configured with `TEMPO_API_BASE_URL` (`http://10.0.2.2:8080` debug default, `-Ptempo.apiBaseUrl` override, empty release default). On `401 Unauthorized` from an authenticated endpoint, `CloudAccountRepository` SHALL serialize token refresh with a `Mutex` so concurrent requests perform at most one refresh call.

#### Scenario: Concurrent 401 responses trigger a single refresh
- **WHEN** multiple authenticated requests fail with `401 Unauthorized` concurrently while holding the same stale access token
- **THEN** the repository acquires its refresh `Mutex`, calls `POST /v1/auth/refresh` once, persists the rotated tokens, and retries subsequent callers with the fresh access token

#### Scenario: Rejected refresh clears local cloud credentials
- **WHEN** `POST /v1/auth/refresh` responds with `401 Unauthorized`
- **THEN** the repository clears stored cloud credentials and surfaces an unauthenticated/session-revoked state instead of retrying indefinitely

### Requirement: Local-first account management without automatic sign-in
Android SHALL remain strictly local-first: it SHALL NOT automatically create a cloud account on startup, and SHALL only call `POST /v1/accounts` when the user explicitly opts in from Settings → Cloud Account.

#### Scenario: Cold start performs zero cloud requests
- **WHEN** the app launches with `FeatureFlag.CLOUD_ACCOUNT` enabled and no stored cloud credentials
- **THEN** zero HTTP requests are sent to the backend until the user triggers account creation

### Requirement: Optional Google account linking and fresh-device recovery UI
When `FeatureFlag.CLOUD_ACCOUNT` is enabled, Android SHALL allow users to optionally link a Google account from Settings -> Cloud Account or recover an existing linked account on a fresh device via Credential Manager (`TEMPO_GOOGLE_WEB_CLIENT_ID`), display an explicit confirmation dialog on `409 ACCOUNT_MERGE_REQUIRED`, and keep any optional display label strictly local on the device.

#### Scenario: Linking Google account persists display label locally only
- **WHEN** the user links a Google account from Settings -> Cloud Account and `POST /v1/account/link` succeeds
- **THEN** only `{ provider, idToken, confirmMerge }` is sent to the backend, any optional display label stays cached strictly on the device, and the linked provider state updates in Cloud Account settings

#### Scenario: Account merge required prompts explicit user confirmation
- **WHEN** `POST /v1/account/link` responds with `409 Conflict` (`ACCOUNT_MERGE_REQUIRED`)
- **THEN** the app displays a confirmation dialog explaining the accounts will merge and retries with `confirmMerge = true` only after explicit user confirmation

#### Scenario: Fresh-device Sign in with Google recovers account
- **WHEN** the user taps "Sign in with Google" with no local cloud account and `POST /v1/auth/sign-in` returns `200 OK`
- **THEN** the app stores the returned credentials in `KeystoreCloudCredentialStore` (and mirrors to E2EE Block Store when available) and loads the recovered account summary and devices

### Requirement: In-app cloud data export and account deletion UI
When `FeatureFlag.CLOUD_ACCOUNT` is enabled and a cloud account exists, Android SHALL provide **"Export cloud data"** (SAF `CreateDocument` JSON export) and **"Delete cloud account"** with a confirmation dialog containing all privacy disclosures from `docs/design/privacy-and-data-protection.md`. On deletion success, local Room data SHALL remain untouched, and cloud credentials in Keystore and Block Store SHALL be cleared.

#### Scenario: Deleting cloud account preserves local data and returns to local-only mode
- **WHEN** the user confirms "Delete cloud account" in Settings -> Cloud Account and `DELETE /v1/account` returns `204 No Content`
- **THEN** Keystore cloud credentials and Block Store `tempo_cloud_account_credential_v1` are cleared, local Room data remains intact, and the screen returns to the local-only state

#### Scenario: Exporting cloud data writes JSON via SAF CreateDocument
- **WHEN** the user taps "Export cloud data" and chooses a destination in the system file picker
- **THEN** the app fetches `GET /v1/account/export` and writes the JSON payload to the chosen document URI without modifying local data

### Requirement: Debug-only local network permission on Android 17+
Debug builds targeting API 37+ SHALL declare `android.permission.ACCESS_LOCAL_NETWORK` strictly in the `debug` source set and request it once when entering `CloudAccountScreen` if `TEMPO_API_BASE_URL` targets a local-network address. Release builds SHALL omit the permission and use a no-op effect.

#### Scenario: Debug build on API 37+ requests local network access for 10.0.2.2
- **WHEN** a debug build configured with `http://10.0.2.2:8080` opens Cloud Account settings on API 37+ without `ACCESS_LOCAL_NETWORK` granted
- **THEN** the app requests `android.permission.ACCESS_LOCAL_NETWORK` once so traffic to the emulator host backend succeeds

#### Scenario: Release build omits ACCESS_LOCAL_NETWORK
- **WHEN** the release manifest is merged
- **THEN** `android.permission.ACCESS_LOCAL_NETWORK` is absent from the merged release manifest
