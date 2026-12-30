# Proposal: Offline Cache for Cloud Account Metadata

## Why

In `CloudAccountViewModel`, both `devices` (connected devices) and `linkedProviders` (anonymous vs Google-linked status) live strictly in memory. Opening **Settings → Tempo account** or **Connected devices** offline after a process restart loses the last known device list (falling back to the empty state) and temporarily renders Google-linked accounts as anonymous — which also causes the **Sign out** confirmation dialog to display the wrong unlinked-anonymous warning.

## What Changes

- Introduce a pure-Kotlin domain model `CachedCloudAccountMetadata`, repository port `CloudAccountMetadataStore`, repository flow `CloudAccountRepository.cachedMetadata`, and `ObserveCloudAccountMetadataUseCase`.
- Persist `devices`, `linkedProviders`, and last-updated timestamps bound to `accountId` in a dedicated backup-excluded preferences file (`tempo_cloud_metadata_prefs.xml`), added to both `backup_rules.xml` and `data_extraction_rules.xml`.
- Update `CloudAccountRepositoryImpl` to hydrate cached metadata on startup, refresh it on summary/device/link/sign-in/revoke mutations, invalidate on `accountId` mismatch, and wipe unconditionally on `clearCloudAccount()` (sign-out, account deletion, current-device revocation, rejected refresh `401`) and reconciler resets.
- Hydrate `CloudAccountViewModel` synchronously from cached metadata so both **Account type** and **Connected devices** stay accurate offline, and show a subtle non-blocking offline card (`Offline — showing saved devices` + last updated time) above the cached device list when a refresh fails offline.

## Capabilities

### New Capabilities
- *(none)*

### Modified Capabilities
- `android-cloud-account`: Add `Offline cache for cloud account metadata` requirement covering backup-excluded persistence, account-scoped invalidation/clearing, offline hydration, and non-blocking stale-data banner in Connected devices.

## Impact

- Affected modules: `:app` only (`features/cloud/`, `infrastructure/cloud/`, `core/di/CloudAccountModule.kt`, `res/xml/`, `res/values*/strings.xml`, tests, debug previews).
- Zero changes to `:backend`, `api/openapi.yaml`, Room schemas (`app/schemas/`), or `app/src/screenshotTest/`.
- Stacked on `#295` / PR `#695` (`feat/295-cloud-sync-settings-ui`).
