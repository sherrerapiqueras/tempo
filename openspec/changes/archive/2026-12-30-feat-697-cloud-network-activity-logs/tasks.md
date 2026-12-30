# Tasks

## Domain & Storage
- [x] 1.1 Add `CloudActivityModels.kt`, `CloudLogSanitizer.kt`, `CloudActivityLogStore.kt`, `ObserveCloudActivityUseCase`, and `ClearCloudActivityUseCase` (pure Kotlin, zero `android.*` / `java.time`).
- [x] 1.2 Implement `SharedPrefsCloudActivityLogStore` (FIFO caps 200/300, ingestion sanitization, fail-closed JSON) and `CloudNetworkActivityInterceptor` (metadata only, zero body buffering).
- [x] 1.3 Exclude `tempo_cloud_activity_log_prefs.xml` in `backup_rules.xml` and `data_extraction_rules.xml`.
- [x] 1.4 Bind `CloudActivityLogStore`, attach interceptor in `CloudAccountModule.kt`, and hook safe lifecycle logging + clear-on-sign-out into `CloudAccountRepositoryImpl` and `SyncEngineImpl`.

## Presentation & Localization
- [x] 2.1 Add filled rounded `ic_content_copy.xml` vector drawable.
- [x] 2.2 Extend `SettingsScreen.kt` with 3-level overlay stack (`CLOUD_ACTIVITY`, `CLOUD_RAW_LOGS`) and predictive back, delegating page UI to `CloudActivitySettingsPages.kt`.
- [x] 2.3 Add **Connection activity** entry row to `CloudAccountContent.kt` / `CloudSyncSection.kt` in both signed-in and local-only states.
- [x] 2.4 Add `CloudActivityContract`, `CloudActivityViewModel`, `CloudActivityContent`, `CloudRawLogsContent`, localized EN/ES strings, and Light/Dark previews under `src/debug/`.

## Tests & Verification
- [x] 3.1 Add unit tests: `CloudLogSanitizerTest`, `SharedPrefsCloudActivityLogStoreTest`, `CloudNetworkActivityInterceptorTest`, `CloudActivityViewModelTest`.
- [x] 3.2 Add instrumented Compose UI test `CloudActivityContentTest`.
- [x] 3.3 Run `ktlintFormat`, `ktlintCheck`, `:app:detekt`, `:app:lintDebug`, `:app:testDebugUnitTest`, `:app:compileDebugAndroidTestKotlin`, and `:app:koverVerifyDebug`.
- [x] 3.4 Perform diff review loop against `feat/696-cloud-metadata-offline-cache`, fix any real findings, and archive OpenSpec change in the same PR.
