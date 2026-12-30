## ADDED Requirements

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
