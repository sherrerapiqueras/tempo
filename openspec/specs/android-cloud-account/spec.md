# android-cloud-account Specification

## Purpose

Defines the opt-in Android anonymous cloud account feature, including feature-flag gating, hardware-bound Keystore credential storage excluded from backups, Ktor API client refresh serialization, and local-first account management without automatic sign-in.

## Requirements

### Requirement: Feature-flagged cloud account entry point
Android SHALL gate cloud account initialization and Settings UI behind `FeatureFlag.CLOUD_ACCOUNT` (`activationIssue = 274`, `debug = true`, `release = false`). When disabled, Settings SHALL omit the entry and make zero network calls. When enabled, the entry row SHALL surface account and sync health (`Inactive`, `Active` or relative last sync, `Syncing…`, or a warning-styled failure summary).

#### Scenario: Flag disabled hides UI and prevents network access
- **WHEN** `FeatureFlag.CLOUD_ACCOUNT` is disabled (default in release builds)
- **THEN** the Cloud Account section is not rendered in Settings and no cloud account API request is performed

#### Scenario: Flag enabled exposes Settings Cloud Account section
- **WHEN** `FeatureFlag.CLOUD_ACCOUNT` is enabled (default in debug builds) and no cloud account exists locally
- **THEN** Settings renders the Cloud Account entry row showing `Inactive` and allowing entry into Tempo account settings, with all strings localized across every `values-*/strings.xml` locale

#### Scenario: Healthy synced account shows relative last sync time
- **WHEN** `FeatureFlag.CLOUD_ACCOUNT` is enabled, a cloud account exists locally, sync status is `IDLE`, and `lastSuccessfulSyncAt` is present
- **THEN** the Settings entry row displays `Synced <relative>` (or `Active` before the first successful sync)

#### Scenario: Flag enabled surfaces persistent sync failure from main Settings
- **WHEN** `FeatureFlag.CLOUD_ACCOUNT` is enabled, a cloud account exists locally, and sync status is `FAILED`
- **THEN** the Settings entry row displays `Sync failed — tap for details` with a warning icon and error styling rather than a permanently optimistic `Active` label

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
Android SHALL remain local-first: it SHALL NOT create a cloud account on startup, and SHALL show a pre-activation disclosure before `POST /v1/accounts` or local-only `POST /v1/auth/sign-in`. The disclosure SHALL explain that only shared lists sync (unshared data stays local), that data is encrypted in transit and at rest on Tempo's EU servers (not E2EE), and SHALL link to the Privacy Policy.

#### Scenario: Cold start performs zero cloud requests
- **WHEN** the app launches with `FeatureFlag.CLOUD_ACCOUNT` enabled and no stored cloud credentials
- **THEN** zero HTTP requests are sent to the backend until the user explicitly confirms opt-in

#### Scenario: Tapping Start syncing or Sign in with Google shows disclosure before network call
- **WHEN** no cloud account exists locally and the user taps `Start syncing` or `Sign in with Google`
- **THEN** Tempo displays the pre-activation disclosure dialog describing what leaves the device, what stays local, non-E2EE EU server storage, and a Privacy Policy link, and sends zero HTTP requests until the user confirms

#### Scenario: Dismissing pre-activation disclosure keeps app local-only
- **WHEN** the user cancels or dismisses the pre-activation disclosure dialog
- **THEN** no cloud account is created, Credential Manager is not launched, zero HTTP requests are sent, and the app remains in local-only mode

#### Scenario: Confirming pre-activation disclosure proceeds with selected flow
- **WHEN** the user confirms the pre-activation disclosure dialog
- **THEN** Tempo proceeds with `POST /v1/accounts` (for `Start syncing`) or launches Google sign-in recovery (for `Sign in with Google`)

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

### Requirement: E2EE Block Store cloud credential transfer
Android SHALL provide a `CloudSecretTransferStore` abstraction backed by Google Play Services Block Store (`com.google.android.gms:play-services-auth-blockstore`) using key `tempo_cloud_account_credential_v1` for cloud account credentials. Cloud account credentials SHALL be mirrored to Block Store on anonymous account creation and every refresh-token rotation, and deleted when cloud credentials are cleared.

#### Scenario: Credential mirrored on creation and refresh rotation
- **WHEN** an anonymous cloud account is created or its refresh token rotates while `isEndToEndEncryptionAvailable()` returns `true`
- **THEN** the updated credential is written to Block Store under `tempo_cloud_account_credential_v1` with `shouldBackupToCloud(true)`

#### Scenario: Credential deleted when cloud account is cleared
- **WHEN** local cloud credentials are cleared due to current-device revocation, rejected refresh (`401`), or explicit account deletion
- **THEN** `tempo_cloud_account_credential_v1` is deleted from Block Store in addition to clearing `KeystoreCloudCredentialStore`

#### Scenario: Secrets are never logged or written to ordinary preferences
- **WHEN** cloud credentials are saved, restored, or deleted
- **THEN** secret values are never logged and never persisted in ordinary `SharedPreferences`

### Requirement: Strict E2EE gating and graceful degradation
Before calling `storeBytes` with `shouldBackupToCloud(true)`, Android SHALL check `isEndToEndEncryptionAvailable()`. When E2EE or Block Store is unavailable, Android SHALL NOT store non-E2EE secrets in cloud Block Store, SHALL keep secrets device-local Keystore-wrapped, SHALL NOT block local app functionality, and SHALL report a typed `TransferProtectionStatus` (`E2EE_CLOUD_AVAILABLE`, `LOCAL_ONLY_NO_DEVICE_LOCK`, or `UNAVAILABLE`).

#### Scenario: No device lock prevents cloud Block Store writes
- **WHEN** `isEndToEndEncryptionAvailable()` returns `false`
- **THEN** `storeBytes` is never called for cloud backup, local Keystore storage continues to work, and status reports `LOCAL_ONLY_NO_DEVICE_LOCK`

#### Scenario: Unavailable Play Services degrades gracefully
- **WHEN** Block Store IPC throws `ApiException` or another unavailability error
- **THEN** no exception crashes the app, local functionality continues uninterrupted, and status reports `UNAVAILABLE`

### Requirement: Startup and resume restore-trap handling
When `FeatureFlag.CLOUD_ACCOUNT` is enabled, Android SHALL run a non-blocking `Dispatchers.IO` restore check on startup and resume using local Play Services IPC only (zero Tempo server requests). The check SHALL handle all four states of the 2×2 restore-trap matrix plus a newer-local-token guard, and preserve `CloudRestoreState.RestoredWithoutLocalData` across subsequent checks until local user data exists.

#### Scenario: Restored credential with empty local database
- **WHEN** local `KeystoreCloudCredentialStore` is empty, Block Store contains a credential, and the local database has no user data
- **THEN** the local credential store is hydrated, `currentAccount` is updated, no local database sync pointers are assumed to exist, and `CloudRestoreState.RestoredWithoutLocalData` is exposed and retained across subsequent resume checks while the local database remains empty

#### Scenario: No credential with existing local database
- **WHEN** neither local storage nor Block Store contains a cloud credential and local user data exists
- **THEN** the app stays cleanly local-only (`CloudRestoreState.LocalOnly`) with local data untouched

#### Scenario: Credential with existing local database
- **WHEN** a cloud credential exists and local user data exists
- **THEN** the app remains in `CloudRestoreState.Active` and mirrors rotated refresh tokens to Block Store when E2EE is available

#### Scenario: No credential with empty local database
- **WHEN** neither local storage nor Block Store contains a cloud credential and the local database is empty
- **THEN** the app remains pure local-only (`CloudRestoreState.LocalOnly`) with zero Tempo server network requests

#### Scenario: Existing local credential is not overwritten by stale Block Store copy
- **WHEN** both local `KeystoreCloudCredentialStore` and Block Store contain credentials
- **THEN** the local credential is preserved and never blindly overwritten by Block Store; if E2EE is available and the local credential has a newer `expiresAt` for the same account and device, the local credential is mirrored back to Block Store

#### Scenario: Disabled cloud feature flag skips restore probe
- **WHEN** `FeatureFlag.CLOUD_ACCOUNT` is disabled
- **THEN** the restore check performs zero Block Store IPC calls, zero database queries, and zero network requests

### Requirement: Cloud Account protection status and recovery UI
Cloud Account settings SHALL display the current `TransferProtectionStatus` (`E2EE_CLOUD_AVAILABLE` confirmation, or a non-blocking notice for `LOCAL_ONLY_NO_DEVICE_LOCK` suggesting setting a device lock or linking Google, or `UNAVAILABLE`) using non-technical user-facing copy and semantic status styling. When `restoreState` is `RestoredWithoutLocalData`, Cloud Account settings SHALL display a non-blocking recovery banner.

#### Scenario: Missing device lock displays non-blocking notice
- **WHEN** `transferProtectionStatus` is `LOCAL_ONLY_NO_DEVICE_LOCK`
- **THEN** Cloud Account settings displays a non-blocking recovery notice suggesting setting a device lock or linking Google while keeping all other actions usable

#### Scenario: Restored without local data displays recovery banner
- **WHEN** `restoreState` is `RestoredWithoutLocalData`
- **THEN** Cloud Account settings displays a non-blocking banner indicating the cloud account was restored without local data

### Requirement: Cloud sync status, actionable failure messages, and manual sync
When `FeatureFlag.CLOUD_ACCOUNT` is enabled and an account exists locally, Tempo account settings SHALL display a top sync section with non-blocking status (`IDLE`, `SYNCING`, `FAILED`), last successful sync time (or never synced), pending change count when non-zero, and an immediate manual `Sync now` action. On failure, it SHALL show an actionable, localized, privacy-safe message without modal dialogs or sensitive data.

#### Scenario: Healthy idle state shows last successful sync and allows manual sync
- **WHEN** a cloud account is active, sync status is `IDLE`, and `lastSuccessfulSyncAt` is present
- **THEN** Tempo account settings displays an up-to-date status, the formatted last successful sync time, and an enabled `Sync now` action that executes an immediate manual sync cycle

#### Scenario: Active sync disables duplicate manual triggers and cancellation resets state
- **WHEN** sync status is `SYNCING`
- **THEN** Tempo account settings displays a syncing indicator and disables `Sync now` until the cycle finishes; if cancelled mid-flight, persisted sync status does not remain stuck on `SYNCING`

#### Scenario: Failed sync displays actionable message and preserves last success even offline
- **WHEN** sync status is `FAILED` (for example `NETWORK`, `RATE_LIMITED`, `SERVER`, `AUTH`, `CONFLICT`, or `PERMANENT_REJECTION`) or a manual sync fails offline
- **THEN** Tempo account settings displays the failure state immediately, keeps `lastSuccessfulSyncAt` visible, shows an actionable localized message explaining what the user can do next, and allows manual retry via `Sync now` without displaying a blocking modal

#### Scenario: Pending changes are visible without leaking item content
- **WHEN** `pendingChangeCount` is greater than zero
- **THEN** Tempo account settings displays the localized count of pending changes without showing any task titles, category names, or entity identifiers

#### Scenario: Sync unavailable when API base URL is blank
- **WHEN** the build has a blank `TEMPO_API_BASE_URL`
- **THEN** the `Sync now` action is disabled and the sync section displays a localized message indicating the cloud server is not configured in this build

### Requirement: Account type status and sign-out with local-data disclosure
When `FeatureFlag.CLOUD_ACCOUNT` is enabled and an account exists, Tempo account settings SHALL label it **Anonymous** or **Linked with Google**, keep Google linking reachable for anonymous accounts, and offer a neutral **Sign out** separate from destructive **Delete cloud account**. Confirming **Sign out** SHALL disclose that local data stays intact, then revoke best-effort and clear locally.

#### Scenario: Anonymous account displays anonymous status and Google link entry point
- **WHEN** a cloud account exists locally and `linkedProviders` does not include `GOOGLE`
- **THEN** Tempo account settings labels the account as anonymous and displays the entry point to link a Google account

#### Scenario: Linked account displays Google-linked status and local-only label
- **WHEN** a cloud account exists locally and `linkedProviders` includes `GOOGLE`
- **THEN** Tempo account settings labels the account as linked with Google and shows any device-local display label marked as stored only on this device

#### Scenario: Sign-out confirmation clearly states local data stays on device
- **WHEN** the user taps `Sign out`
- **THEN** Tempo displays a confirmation dialog stating that local categories, tasks, and other data remain intact on this device, that sync stops on this device, and that the cloud account itself is not deleted; an additional caution bullet is displayed when the account is anonymous and unlinked

#### Scenario: Confirming sign-out revokes best-effort and clears locally even offline
- **WHEN** the user confirms `Sign out`
- **THEN** Tempo attempts best-effort revocation of the current device with a short timeout and unconditionally clears Keystore and Block Store credentials, cancels scheduled sync work, clears sync metadata, keeps all live local Room data intact, and returns to the local-only opt-in state

#### Scenario: Cancelling sign-out keeps session active
- **WHEN** the user cancels or dismisses the sign-out confirmation dialog
- **THEN** cloud credentials, sync schedule, and active account state remain unchanged

### Requirement: Offline cache for cloud account metadata
When `FeatureFlag.CLOUD_ACCOUNT` is enabled, Android SHALL persist non-secret account metadata (`devices`, `linkedProviders`, and update timestamps) bound to the active `accountId` in `tempo_cloud_metadata_prefs.xml`, excluded from Auto Backup and device-to-device transfer. Cached metadata SHALL hydrate account type and connected devices immediately offline, clear on account mismatch/sign-out/deletion/revocation, and remain visible behind a non-blocking offline banner when refreshing fails.

#### Scenario: Metadata prefs excluded from backup and transfer
- **WHEN** Android Auto Backup or device-to-device transfer rules are evaluated
- **THEN** `tempo_cloud_metadata_prefs.xml` is excluded from legacy Auto Backup, cloud backup, and device transfer

#### Scenario: Offline launch hydrates cached devices and Google-linked status
- **WHEN** a cloud account exists locally with cached metadata and the backend is unreachable
- **THEN** Tempo account settings immediately reflects the cached `linkedProviders` (including Google-linked status and sign-out dialog copy) and Connected devices displays the cached device list

#### Scenario: Failed device refresh preserves cached devices with offline banner
- **WHEN** refreshing Connected devices fails due to a transient/network error while cached devices exist
- **THEN** Tempo keeps the cached device list visible and displays a non-blocking offline card showing the last update time and retry guidance

#### Scenario: Account clear or switch invalidates cached metadata
- **WHEN** credentials are cleared (sign-out, account deletion, current-device revocation, or rejected refresh `401`) or the active `accountId` changes
- **THEN** `tempo_cloud_metadata_prefs.xml` is cleared so metadata never leaks across sessions or accounts

### Requirement: Cloud network activity history and sanitized raw log viewer
When `FeatureFlag.CLOUD_ACCOUNT` is enabled, Tempo account settings SHALL expose a **Connection activity** submenu (in both signed-in and local-only modes) showing readable HTTP request cards and a **View raw log** screen. Tempo SHALL capture only its own sanitized metadata (no global `logcat`, no bodies, no secrets or user content) in a backup-excluded ring buffer cleared on sign-out, deletion, or manual confirmation.

#### Scenario: Local-only mode shows empty connection activity proving zero outbound requests
- **WHEN** no cloud account exists locally and the user opens **Connection activity** from Tempo account settings
- **THEN** Tempo displays an empty state confirming zero requests have been recorded and keeps the **View raw log** button accessible

#### Scenario: Network requests appear as readable Tempo cards with expandable sanitized details
- **WHEN** Tempo sends or receives a backend API call
- **THEN** **Connection activity** displays a readable card with operation name, direction, status, duration, and timestamp; expanding it reveals only sanitized method/path, byte sizes, `X-Request-Id`, and safe error info without tokens, query strings, or bodies

#### Scenario: Ingestion redacts credentials, emails, and user content
- **WHEN** a network path, correlation ID, or internal log message contains Bearer tokens, JWTs, emails, secret parameters, query strings, or dynamic device IDs
- **THEN** the sanitizer redacts or strips those values before persistence so they never appear in readable cards, raw logs, or clipboard exports

#### Scenario: Raw technical log supports copy and confirmed clear
- **WHEN** the user opens **View raw log**
- **THEN** Tempo shows chronological sanitized HTTP and app lifecycle lines in monospace, allows copying the sanitized log with `ExpressiveSnackbarHost` feedback, and clears stored entries only after explicit confirmation

#### Scenario: Activity log prefs are excluded from backups and cleared with credentials
- **WHEN** backup rules are evaluated or cloud credentials are cleared (sign-out, deletion, current-device revoke, or `401` refresh rejection)
- **THEN** `tempo_cloud_activity_log_prefs.xml` is excluded from Auto Backup and device-to-device transfer, and all stored activity entries are wiped unconditionally
