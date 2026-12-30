# Design

## Context

See `proposal.md` for motivation and scope. On `origin/main` (`0c5c6ef7`), the backend and client foundations for epic #275 are already implemented:

- `features/cloud/presentation/` already hosts `CloudAccountScreen`, `CloudAccountContent`, `CloudAccountContract`, `CloudAccountViewModel` (620 lines, 13 constructor parameters), `CloudDevicesContent`, `CloudLinkingCards`, `CloudTransferCards`, and `CloudAccountDataComponents`.
- `CloudAccountRepository.clearCloudAccount()` atomically clears Keystore + Block Store credentials, flips `currentAccount` to `null`, and sets `restoreState = LocalOnly`. `CloudAccountRepository.revokeDevice(deviceId)` calls `DELETE /v1/devices/{deviceId}`.
- `SyncChangeObserver` observes `cloudAccountRepository.currentAccount`: when `accountId` transitions to `null`, it detaches the `pending_changes` Room observer, cancels all sync workers, and calls `syncEngine.clearSyncState()` (leaving live local Room data intact).
- `SyncStatusRepository.status: StateFlow<SyncStatusSnapshot>` exposes `status` (`IDLE`, `SYNCING`, `FAILED`), `lastSuccessfulSyncAt`, `lastAttemptAt`, `pendingChangeCount`, `consecutiveFailures`, and `lastFailure` (`SyncFailureInfo(kind, errorCode, retryAfterSeconds)`).
- `SyncEngine.syncNow(SyncTrigger.MANUAL)` is serialized by `syncMutex` and updates `SyncStateEntity` (`STATUS_SYNCING` → `STATUS_IDLE` / `STATUS_FAILED`).
- `SettingsViewModel` previously injected repositories/schedulers directly under the D3 thin-layer exception.
- `app/src/main/res/` has two locales: `values/` (en) and `values-es/` (es).

## Goals / Non-Goals

**Goals:**
- Close every remaining user-visible gap in #295 using Clean Architecture + MVI + Screen/Content split.
- Surface sync health prominently at the top of Tempo account settings and in the main Settings › Accounts & sync entry row.
- Add plain-language pre-activation and sign-out disclosures matching `docs/design/privacy-and-data-protection.md`.
- Promote all of Settings to `features/settings/domain/` (retiring D3) and decompose `CloudAccountViewModel` with focused delegates.
- Ensure immediate manual sync feedback (including offline failures) with cancellation safety.

**Non-Goals:**
- Changing backend endpoints, `api/openapi.yaml`, Room schema, or sync wire format.
- Adding a separate pause-sync toggle while signed in (cloud off by default = flag off in release + `currentAccount == null`; sign-out stops sync).
- Changing `FeatureFlag.CLOUD_ACCOUNT` release default (`false`).

## Decisions

### 1. Full promotion of Settings to `features/settings/domain/` (retiring D3)
**Decision:** Retire the D3 thin exception in `AGENTS.md` and `presentation-architecture`. Create a pure-Kotlin `features/settings/domain/` layer covering all Settings flows:
- `domain/model/SettingsModels.kt`: `SettingsPreferencesSnapshot` and sealed `SettingsCloudSummary` (`Disabled`, `Inactive`, `Active(lastSuccessfulSyncAt)`, `Syncing(lastSuccessfulSyncAt)`, `Failed(lastSuccessfulSyncAt)`).
- `domain/repository/SettingsWidgetRefresher.kt`: pure-Kotlin `fun interface SettingsWidgetRefresher { suspend fun refresh() }` implemented by `TodayWidgetRefresher` (bound in `core/di/RepositoryModule.kt`).
- `domain/usecase/`:
  - `ObserveSettingsPreferencesUseCase` (combines theme, retention, missed reminders, vacation mode, and focus defaults using injected `Clock`).
  - `ObserveSettingsCloudSummaryUseCase` (returns `flowOf(SettingsCloudSummary.Disabled)` when `CLOUD_ACCOUNT` is off so zero cloud/sync flows are collected; otherwise combines `ObserveCloudAccountUseCase` and `ObserveSyncStatusUseCase`).
  - `UpdateThemeSettingsUseCase` (`setThemeMode`, `suspend fun setUseTempoColors` with best-effort widget refresh rethrowing `CancellationException`).
  - `UpdateFocusDefaultsUseCase` (`setSessionLength`, `setBreakLength`).
  - `UpdateMissedReminderSettingsUseCase` (`setEnabled`, `setCatchUpTime`, syncing `MissedReminderScheduler`).
  - `UpdateVacationModeUseCase` (`setPaused`, `setPlannedEnd` using injected `Clock`).
- `features/backup/domain/usecase/InspectBackupUseCase.kt` so `SettingsBackupDelegate` depends only on use cases (not `BackupRepository` directly).
- `SettingsContract.UiState` stores `cloudSummary: SettingsCloudSummary = SettingsCloudSummary.Disabled` and exposes `isCloudAccountAvailable` / `isCloudAccountActive` as derived properties.

**Alternative considered:** Keeping D3 and only adding read-only sync status to `SettingsViewModel`. Rejected by the user in `/grill-me` so Settings has one uniform Clean Architecture structure rather than an ongoing exception.

### 2. Cloud & Sync domain use cases + `CloudAccountViewModel` decomposition
**Decision:** Add focused pure-Kotlin use cases:
- `features/sync/domain/usecase/ObserveSyncStatusUseCase.kt`
- `features/sync/domain/usecase/RequestManualSyncUseCase.kt`
- `features/cloud/domain/usecase/SignOutCloudAccountUseCase.kt`
- `features/cloud/domain/usecase/IsCloudServerConfiguredUseCase.kt` (wraps `@CloudApiBaseUrl`, so ViewModel never reads `BuildConfig`).

Extract focused collaborators under `features/cloud/presentation/` (mirroring `SettingsBackupDelegate` / `SettingsFeatureFlagsDelegate`):
- `CloudAccountSyncDelegate`: observes `ObserveSyncStatusUseCase`, exposes `isServerConfigured`, and handles `SyncNowClicked`.
- `CloudAccountLifecycleDelegate`: owns export, delete, and sign-out flows (injecting `ExportCloudDataUseCase`, `DeleteCloudAccountUseCase`, `SignOutCloudAccountUseCase`, `BackupFileDataSource`).
- `CloudSyncFailureFormatter`: pure `SyncFailureInfo?.toActionableMessageRes(): Int`.

`CloudAccountViewModel` keeps its public `uiState`, `uiEffect`, and `onEvent` API unchanged.

### 3. Direct manual sync execution & cancellation safety
**Decision:** `RequestManualSyncUseCase` invokes `syncEngine.syncNow(SyncTrigger.MANUAL)` directly (serialized by `syncMutex`) instead of enqueueing WorkManager `NetworkType.CONNECTED`. This guarantees immediate `SYNCING` → success / `NETWORK` failure feedback even when the device is offline, while WorkManager periodic/debounced jobs continue covering background retries.

**Cancellation invariant:** In `SyncEngineImpl.syncNow`, wrap `executeCycle(account.accountId)` in `try { ... } catch (e: CancellationException) { withContext(NonCancellable) { stateStore.resetStuckSyncing(account.accountId) }; throw e }`. If `sync_state.status` is still `STATUS_SYNCING` for the same `accountId`, restore `STATUS_FAILED` (when `lastErrorKind != null`) or `STATUS_IDLE` (preserving `lastSuccessfulSyncAt`, error metadata, and `consecutiveFailures`) so leaving Tempo account settings mid-sync never leaves the UI stuck on `Syncing…`.

### 4. Best-effort sign-out with guaranteed offline local clear & transaction boundaries
**Decision:** `SignOutCloudAccountUseCase`:
1. Reads `current = cloudAccountRepository.currentAccount.value`.
2. If `current != null`, attempts `cloudAccountRepository.revokeDevice(current.deviceId)` inside `withTimeoutOrNull(3_000L)`. Non-cancellation errors and timeouts are absorbed so sign-out works offline and never hangs; outer coroutine cancellation propagates normally.
3. Unconditionally calls `cloudAccountRepository.clearCloudAccount()` (inside `NonCancellable` after attempting revocation only? — actually only outside catch so caller cancellation before clear doesn't swallow cancellation; wait: `clearCloudAccount()` always runs on normal completion, timeout, or revoke failure).

**Boundary separation:** `CloudAccountRepositoryImpl.clearCloudAccount()` clears Keystore + Block Store under `refreshMutex` and sets `currentAccount = null`. Outside that lock, `SyncChangeObserver` observes `currentAccount` becoming `null`, detaches the Room `pending_changes` observer, cancels WorkManager sync jobs, and runs `SyncLocalApplier.clearSyncState()` in a Room transaction (keeping all live local Room rows intact).

### 5. Pre-activation disclosure for both local-only entry flows
**Decision:** `CloudAccountContract.UiState` tracks `pendingActivationAction: PendingActivationAction?` (`CREATE_ANONYMOUS` or `SIGN_IN_GOOGLE`). Tapping either "Start syncing" or "Sign in with Google" while `account == null` opens `CloudPreActivationDialog` without issuing network calls or launching Credential Manager. Confirming clears the flag and triggers the selected action; dismissing clears the flag with zero side effects. `PrivacyPolicyClicked` emits `UiEffect.OpenPrivacyPolicy`, handled in `CloudAccountScreen` via the existing `openPrivacyPolicy(context)` helper (keeping `CloudAccountContent` pure).

### 6. Visual hierarchy & main Settings entry row
**Signed-in Tempo account section order:**
1. **Sync** (`CloudSyncStatusSection`): state row (semantic icon/spinner, state title, last synced / never synced, pending changes plural when > 0, actionable privacy-safe failure text, blank-server notice) + full-width `Sync now` row.
2. **Account**: explicit **Account type** row (`Anonymous account` vs `Linked with Google`) at top, followed by Account ID, Connected devices, and Transfer protection status.
3. **Account recovery**: Link Google / Linked with Google + local-only display label.
4. **Cloud data & session**: Export cloud data, neutral **Sign out** row, destructive red **Delete cloud account** row.

**Settings › Accounts & sync › Tempo account row (`cloudAccountEntry`):**
- `Disabled` → hidden
- `Inactive` → `Inactive`
- `Active` → `Synced <relative>` when `lastSuccessfulSyncAt != null`, else `Active`
- `Syncing` → `Syncing…`
- `Failed` → `Sync failed — tap for details` with `R.drawable.ic_warning` and `MaterialTheme.colorScheme.error` tint on icon & subtitle.

### 7. Actionable, privacy-safe sync failure mapping
`CloudSyncFailureFormatter` maps every `SyncFailureKind` (`NETWORK`, `RATE_LIMITED`, `SERVER` + `SYNC_CURSOR_EXPIRED`, `SERVER`, `AUTH` + `FORBIDDEN`, `AUTH`, `CONFLICT`, `PERMANENT_REJECTION`, `UNKNOWN`) to localized `@StringRes Int` strings with zero task titles, category names, cursors, tokens, idempotency keys, or account IDs.

### 8. Adaptability across window size classes (`docs/agents/UI_UX.md`)
Compact (<600dp), medium (600–1199dp), and expanded (≥1200dp) widths share the single-column scrollable layout hosted inside `SettingsPageScaffold` (which resolves size classes via `currentWindowAdaptiveInfo()` / `isFloatingNavigationRailLayout()`). No fixed screen-tuned widths are introduced; dialog bodies use `verticalScroll(rememberScrollState())` for 360dp and short landscape windows (<480dp height); `Sync now` is a full-width row with ≥48dp touch height; AlertDialogs support keyboard focus and Escape-to-dismiss natively.

## Risks / Trade-offs

- **[Risk] Cancelling `CloudAccountViewModel` mid-manual sync** → Mitigation: `SyncEngineImpl` resets `STATUS_SYNCING` inside `withContext(NonCancellable)` on `CancellationException`, and WorkManager periodic/debounced sync still handles background durability.
- **[Risk] Sign-out while offline takes up to 3 s waiting on `revokeDevice`** → Mitigation: `3_000L` ms timeout caps the wait; offline DNS/connect failures usually return immediately as `NetworkError`, and `clearCloudAccount()` always proceeds.
- **[Risk] Full Settings promotion touches multiple ViewModel tests and `SettingsContract.UiState` call sites** → Mitigation: update every call site cleanly, preserve `isCloudAccountAvailable`/`isCloudAccountActive` as derived properties where convenient, and add dedicated unit tests for every new Settings use case.
- **[Risk] Detekt baseline frozen at 155 & Kover sync threshold (90% line / 75% branch)** → Mitigation: keep delegates and composables small, test both branches of `resetStuckSyncing`, and never add baseline entries.
- **[Risk] `lintDebug` fails on missing/extra translations** → Mitigation: add every new key simultaneously to `values/strings.xml` and `values-es/strings.xml`.
