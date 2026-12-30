## ADDED Requirements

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
