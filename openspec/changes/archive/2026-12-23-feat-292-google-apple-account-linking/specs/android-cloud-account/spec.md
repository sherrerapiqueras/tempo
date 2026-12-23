## ADDED Requirements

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
