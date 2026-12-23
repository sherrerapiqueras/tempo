## ADDED Requirements

### Requirement: In-app cloud data export and account deletion UI
When `FeatureFlag.CLOUD_ACCOUNT` is enabled and a cloud account exists, Android SHALL provide **"Export cloud data"** (SAF `CreateDocument` JSON export) and **"Delete cloud account"** with a confirmation dialog containing all privacy disclosures from `docs/design/privacy-and-data-protection.md`. On deletion success, local Room data and Drive backup passphrase SHALL remain untouched, and cloud credentials in Keystore and Block Store SHALL be cleared.

#### Scenario: Deleting cloud account preserves local data and returns to local-only mode
- **WHEN** the user confirms "Delete cloud account" in Settings -> Cloud Account and `DELETE /v1/account` returns `204 No Content`
- **THEN** Keystore cloud credentials and Block Store `tempo_cloud_account_credential_v1` are cleared, local Room data and Drive backup passphrase remain intact, and the screen returns to the local-only state

#### Scenario: Exporting cloud data writes JSON via SAF CreateDocument
- **WHEN** the user taps "Export cloud data" and chooses a destination in the system file picker
- **THEN** the app fetches `GET /v1/account/export` and writes the JSON payload to the chosen document URI without modifying local data
