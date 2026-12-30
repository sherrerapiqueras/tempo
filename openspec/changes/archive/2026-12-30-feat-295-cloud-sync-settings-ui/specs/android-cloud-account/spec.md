## MODIFIED Requirements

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

## ADDED Requirements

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
