# Design: Cloud Network Activity History and Sanitized Raw Log Viewer

## Decisions

1. **Tempo-owned capture, zero global `logcat`:**
   - Capture HTTP metadata strictly via an OkHttp interceptor attached to `CloudAccountModule.provideCloudHttpClient()`.
   - Never read request/response bodies (zero buffering, zero chance of capturing task titles or tokens) and never read `Authorization` or `Cookie` headers.
   - Record internal app lifecycle events via `CloudActivityLogStore.recordAppLog(...)` from `CloudAccountRepositoryImpl` and `SyncEngineImpl`.

2. **Sanitization at ingestion (before persistence):**
   - `CloudLogSanitizer` strips query/fragment strings, collapses dynamic path IDs (`/v1/account/devices/<id>` → `/v1/account/devices/{id}`), validates `X-Request-Id` against `^[A-Za-z0-9._-]{1,64}$`, strips control chars/newlines, and redacts `Bearer` tokens, JWTs, emails, and secret `key=value` pairs.

3. **Backup-excluded bounded circular persistence:**
   - Stored in `tempo_cloud_activity_log_prefs.xml` (excluded in `backup_rules.xml` and `data_extraction_rules.xml`).
   - FIFO ring buffer caps: `200` network entries + `300` app log entries.
   - Fails closed (clears + empty snapshot) on corrupt JSON.
   - Cleared unconditionally on `clearCredentialsLocked()` (sign-out, delete, current-device revoke, `401` refresh rejection) and via explicit user confirmation.

4. **Navigation & UI inside Settings overlay:**
   - Extend `SettingsPage` with `CLOUD_ACTIVITY` and `CLOUD_RAW_LOGS`, supporting a 3-level sliding overlay stack with predictive back (`CLOUD_RAW_LOGS` → `CLOUD_ACTIVITY` → `CLOUD_ACCOUNT` → `MAIN`).
   - Entry row is visible both under **Sync** (signed in) and under **Transparency** (local-only) so users can confirm `0` outbound requests before opting in.
   - Readable cards use Tempo styling (`RoundedCornerShape(24.dp)`, `surfaceContainerLow`, filled rounded `ic_check_circle` / `ic_warning`, tap-to-expand sanitized details).
   - Empty states follow Tempo's canonical layout (`emptyStateTitle` @ `0.6f`, `bodyMedium` @ `0.4f`, `TempoSpacing.CENTERED_CONTENT_VERTICAL_BIAS`).
   - Raw log view displays chronological sanitized `[HTTP]` and `[APP/<LEVEL>]` monospaced entries with **Copy** and **Clear** actions using `ExpressiveSnackbarHost`.
   - Adaptive layout: unchanged single-column scrollable list inside `SettingsPageScaffold` across compact, medium, and expanded window size classes.
