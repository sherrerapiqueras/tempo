# Tasks

## Domain & Storage
- [x] 1.1 Add `CachedCloudAccountMetadata`, `CloudAccountMetadataStore`, `CloudAccountRepository.cachedMetadata`, and `ObserveCloudAccountMetadataUseCase` (pure Kotlin, zero `android.*` / `java.time`).
- [x] 1.2 Implement `SharedPrefsCloudAccountMetadataStore` (`tempo_cloud_metadata_prefs`, synchronized, fail-closed JSON, `accountId` check).
- [x] 1.3 Exclude `tempo_cloud_metadata_prefs.xml` in `backup_rules.xml` and `data_extraction_rules.xml` (`cloud-backup` and `device-transfer`).
- [x] 1.4 Bind `CloudAccountMetadataStore` in `CloudAccountModule.kt`.

## Repository
- [x] 2.1 Wire `metadataStore` and `clock` into `CloudAccountRepositoryImpl` (defaulting to an in-memory store in the internal test constructor).
- [x] 2.2 Hydrate, update on summary/devices/link/sign-in/create/revoke, and clear on sign-out/delete/current-device revoke/`401`/reconciler reset.

## Presentation & Localization
- [x] 3.1 Add `devicesUpdatedAt` and `isDevicesRefreshOffline` to `CloudAccountContract.UiState` and hydrate/update in `CloudAccountViewModel`.
- [x] 3.2 Add localized offline banner strings to `values/strings.xml` and `values-es/strings.xml`.
- [x] 3.3 Render `CloudDevicesOfflineCard` above cached devices in `CloudDevicesContent.kt` and add `CloudDevicesOfflineCachedPreview` under `src/debug/`.

## Tests & Verification
- [x] 4.1 Add unit tests for `SharedPrefsCloudAccountMetadataStore`, repository cache lifecycle, and ViewModel offline hydration/failure handling.
- [x] 4.2 Add instrumented Compose UI test for cached devices + offline banner in `CloudAccountContentTest.kt`.
- [x] 4.3 Run `ktlintFormat`, `ktlintCheck`, `:app:detekt`, `:app:lintDebug`, `:app:testDebugUnitTest`, `:app:compileDebugAndroidTestKotlin`, and `:app:koverVerifyDebug`.
- [x] 4.4 Perform diff review loop against `feat/295-cloud-sync-settings-ui`, fix any real findings, and archive OpenSpec change in the same PR.
