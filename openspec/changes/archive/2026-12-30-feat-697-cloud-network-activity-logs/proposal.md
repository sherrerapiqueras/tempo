# Proposal: Cloud Network Activity History and Sanitized Raw Log Viewer

## Why

Users opting into Tempo Cloud deserve verifiable transparency over every API call entering and leaving their device, plus a practical raw technical log view for diagnosing sync or connectivity issues — without any risk of leaking tokens, credentials, emails, or user content.

## What Changes

- Introduce a pure-Kotlin domain model (`CloudActivityModels.kt`), strict ingestion sanitizer (`CloudLogSanitizer.kt`), storage port (`CloudActivityLogStore.kt`), and use cases (`ObserveCloudActivityUseCase`, `ClearCloudActivityUseCase`).
- Implement `CloudNetworkActivityInterceptor` (OkHttp interceptor reading only method, sanitized path, byte sizes, HTTP status, duration, and `X-Request-Id` — never request/response bodies or auth/cookie headers) attached to `CloudAccountModule.provideCloudHttpClient()`.
- Implement `SharedPrefsCloudActivityLogStore` (`tempo_cloud_activity_log_prefs.xml`), a backup-excluded bounded circular buffer (~200 network + ~300 internal Tempo app log entries) so background WorkManager syncs remain visible across restarts; never reads global Android `logcat`.
- Record privacy-safe lifecycle events from `CloudAccountRepositoryImpl` and `SyncEngineImpl`, and wipe the activity log unconditionally on `clearCloudAccount()` / `clearCredentialsLocked()` (sign-out, account deletion, current-device revocation, `401` refresh rejection).
- Add a **Connection activity** submenu inside Tempo account (reachable both when signed in under **Sync** and in local-only mode under **Transparency** so users can confirm zero requests left the device), featuring readable Tempo-styled cards, expandable sanitized details, canonical empty state, and a bottom button opening a monospaced **Raw technical log** view with **Copy** and **Clear** actions (`ExpressiveSnackbarHost`).

## Capabilities

### New Capabilities
- *(none)*

### Modified Capabilities
- `android-cloud-account`: Add `Cloud network activity history and sanitized raw log viewer` requirement covering Tempo-owned capture, ingestion redaction, backup-excluded persistence, automatic/manual clearing, and dual readable/raw UI.

## Impact

- Affected modules: `:app` only (`features/cloud/`, `features/sync/data/engine/SyncEngineImpl.kt`, `features/settings/presentation/`, `infrastructure/cloud/`, `core/di/CloudAccountModule.kt`, `res/xml/`, `res/drawable/ic_content_copy.xml`, `res/values*/strings.xml`, tests, debug previews).
- Zero changes to `:backend`, `api/openapi.yaml`, Room schemas (`app/schemas/`), or `app/src/screenshotTest/`.
- Stacked on `#696` / PR `#699` (which is stacked on `#295` / PR `#695`).
