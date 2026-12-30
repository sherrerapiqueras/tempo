# Design: Offline Cache for Cloud Account Metadata

## Context

`CloudAccountRepositoryImpl` already persists hardware-bound credentials and `localDisplayLabel` in `tempo_cloud_secret_prefs`, while `SyncEngineImpl` persists sync status and `lastSuccessfulSyncAt`. However, `devices` and `linkedProviders` are fetched into memory inside `CloudAccountViewModel` and never persisted.

## Decisions

1. **Dedicated non-secret metadata file (`tempo_cloud_metadata_prefs.xml`):**
   - Keeps metadata separate from hardware-bound Keystore token rotation in `tempo_cloud_secret_prefs.xml`.
   - Still excluded from `backup_rules.xml` and `data_extraction_rules.xml` (`cloud-backup` and `device-transfer`) so stale device lists and account identifiers never leak across device restores.
   - Serialized as a single JSON blob under a lock (`Any()`), failing closed (clear + return `null`) on malformed JSON or `accountId` mismatch.

2. **Repository-owned `StateFlow<CachedCloudAccountMetadata?>`:**
   - `CloudAccountRepository` exposes `cachedMetadata: StateFlow<CachedCloudAccountMetadata?>`.
   - `CloudAccountRepositoryImpl` hydrates `_cachedMetadata` synchronously from `metadataStore.read(account.accountId)` when `FeatureFlag.CLOUD_ACCOUNT` is enabled.
   - Mutations stay coherent in one place:
     - `getAccountSummary()` success → `saveLinkedProviders`
     - `listDevices()` success → `saveDevices`
     - `revokeDevice(deviceId)` success (other device) → prune `deviceId` from cached devices
     - `createAnonymousAccount()` success → `clear()` + `saveLinkedProviders(emptyList())`
     - `signInWithGoogle()` success → `clear()` + `saveLinkedProviders(listOf(GOOGLE))`
     - `linkGoogleAccount()` success (non-`MERGE_REQUIRED`) → clear old cache when switched/merged to a different `accountId`, then `saveLinkedProviders`
     - `clearCredentialsLocked()` → unconditional `metadataStore.clear()` + `_cachedMetadata.value = null`
     - Reconciler account changes → clear cache when account becomes `null` or `accountId` changes, otherwise hydrate matching cache.

3. **Offline-first UI in `CloudAccountViewModel` & `CloudDevicesContent`:**
   - `CloudAccountViewModel` hydrates `linkedProviders`, `devices`, and `devicesUpdatedAt` synchronously from `observeCloudAccountMetadata().value` matching `account?.accountId`, and collects subsequent emissions.
   - When `listCloudDevices()` fails with anything other than `CloudError.SessionRevoked`, cached `devices` stay visible and `isDevicesRefreshOffline` turns `true` so `CloudDevicesContent` displays a non-blocking `CloudDevicesOfflineCard` (filled rounded `ic_warning`, `error` tint, title, relative `last updated` timestamp, and retry hint) above the cached device list.
   - When `listCloudDevices()` fails with `CloudError.SessionRevoked`, devices and offline flag clear immediately.
   - Adaptive layout: unchanged single-column scrollable list inside `SettingsPageScaffold` across compact, medium, and expanded window size classes.
