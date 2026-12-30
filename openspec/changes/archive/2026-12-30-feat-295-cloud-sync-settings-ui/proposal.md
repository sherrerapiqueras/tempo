# Proposal

## Why

Issue #295 (`feat: cloud sync settings and account management UI`) is the final open task in epic #275 (`epic: sync API and client sync engine`). Its backend and client foundations are already merged on `main`: anonymous cloud accounts (#290/#291), Google identity linking (#292), cloud export and account deletion (#293), the Android delta sync engine with observable `SyncStatusSnapshot` (#294, PR #692), backend sync endpoints (#296, PR #691), and OpenAPI contract tests (#297, PR #694).

What is missing is the complete, honest user-facing control surface in Settings › Accounts & sync › Tempo account: today a user can opt in, link Google, manage devices, export cloud data, and delete their account, **but** opting in skips an explicit disclosure of what leaves the device, there is zero visibility into sync status or failures, there is no manual "Sync now" action, account type (anonymous vs linked) is not stated explicitly at the top level, and there is no sign-out flow explaining what happens to local data. This change makes "cloud is optional and local-first" visible and actionable rather than merely architectural, and promotes Settings to the full Clean Architecture domain structure now that multi-repository orchestration warrants it.

## What Changes

- **Pre-activation disclosure before opting in (both flows):** Turning on Tempo cloud — tapping either "Start syncing" (anonymous account) or "Sign in with Google" when no account exists locally — opens a confirmation dialog before creating an account, launching Credential Manager, or sending any network request. It states plainly what leaves the device (only shared categories, their sections, and their tasks in milestone 2.0), what stays local-only (unshared lists, Inbox, habits, chains, focus sessions, attachments, and settings), that synced data is encrypted in transit and at rest on Tempo's EU servers (**not** end-to-end encrypted), and links to the Privacy Policy via `openPrivacyPolicy(context)`.
- **No separate pause-sync toggle:** "Cloud off by default" remains `FeatureFlag.CLOUD_ACCOUNT` (`release = false`) plus `currentAccount == null` (local-only until explicit opt-in). Signing out stops sync while keeping local data intact.
- **Sync status section and direct manual "Sync now":** Placed first inside the signed-in Tempo account screen, consuming `SyncStatusRepository.status` (`StateFlow<SyncStatusSnapshot>`):
  - Current state (`IDLE` / up to date, `SYNCING`, `FAILED`), last successful sync timestamp (or "Not synced yet"), and pending change count plural when non-zero.
  - Actionable, privacy-safe failure copy mapped from `SyncFailureKind` and known `errorCode`s (without exposing task titles, cursors, tokens, idempotency keys, or account IDs), never blocking local usage with modal dialogs.
  - Manual "Sync now" action calling `syncEngine.syncNow(SyncTrigger.MANUAL)` directly through `RequestManualSyncUseCase` (serialized by `syncMutex`) for immediate `SYNCING` / success / offline `NETWORK` feedback, with a `CancellationException` guard in `SyncEngineImpl` so `STATUS_SYNCING` never sticks if cancelled mid-flight. WorkManager periodic/debounced sync continues covering retries. Disabled when `SYNCING`, busy, or `TEMPO_API_BASE_URL` is blank.
- **Main Settings entry row reflects sync health:** Updates `cloudAccountEntry` in `BackupSection` to show `Inactive`, `Active` (or `Synced <relative>` when `lastSuccessfulSyncAt != null`), `Syncing…`, or `Sync failed — tap for details` with warning icon and error color tint when failing.
- **Signed-in 4-section hierarchy, account type clarity, and sign-out flow:**
  1. **Sync** (status, last sync, pending count, failure message, blank-server notice, full-width `Sync now`).
  2. **Account** (explicit **Account type**: `Anonymous account` or `Linked with Google`, Account ID, Connected devices, Transfer protection).
  3. **Account recovery** (Link Google / Linked with Google + local-only display label).
  4. **Cloud data & session** (Export cloud data, neutral **Sign out**, destructive red **Delete cloud account**).
  - **Sign out** performs a best-effort device revocation (`DELETE /v1/devices/{currentDeviceId}`) bounded by a short timeout (~3 s), followed unconditionally by `clearCloudAccount()` (works cleanly offline; triggers `SyncChangeObserver` to cancel workers and clear sync metadata without deleting live Room data). The confirmation dialog states unambiguously that all local data stays intact, sync stops on this device, and the cloud account is not deleted from Tempo's servers — adding an extra caution bullet when `!isGoogleLinked`.
- **Full promotion of Settings to Clean Architecture (retiring D3):** Creates `features/settings/domain/` (`model/`, `repository/`, and pure-Kotlin `usecase/` classes covering theme, focus defaults, vacation mode, completed-task retention, missed reminders, backup inspection, and cloud summary). Refactors `SettingsViewModel` and `SettingsBackupDelegate` onto those use cases, updates `AGENTS.md` and `presentation-architecture`, and decomposes `CloudAccountViewModel` by extracting `CloudAccountSyncDelegate`, `CloudAccountLifecycleDelegate`, and `CloudSyncFailureFormatter` alongside new pure-Kotlin cloud/sync use cases (`ObserveSyncStatusUseCase`, `RequestManualSyncUseCase`, `SignOutCloudAccountUseCase`, `IsCloudServerConfiguredUseCase`).
- **Previews, localization, and tests:** Adds Light/Dark `@Preview`s in `src/debug/` (no `@Preview` in `src/main/`), localizes every new string in every existing locale (`values/` and `values-es/`) passing `./gradlew lintDebug`, adds unit tests for all new use cases, delegates, cancellation guard, and ViewModels, and adds Compose UI tests covering error/failure, disclosure, sync-now, account type, and sign-out states.

### Explicit non-goals

- Does **not** enable `FeatureFlag.CLOUD_ACCOUNT` in release builds (still gated behind #274 / milestone 2.0 release readiness).
- Does **not** add a separate pause-sync toggle while signed in.
- Does **not** modify backend endpoints, OpenAPI spec, Room schema, or sync engine wire protocol.
- Does **not** implement shared-list creation/invitation/unshare/leave UI (Phase 5, #300/#301).
- Does **not** implement Apple Sign-In UI (backend verifier seam exists; Android client stays Google-only for 2.0).

## Capabilities

### New Capabilities
<!-- None; all user-visible behaviors extend existing capabilities. -->

### Modified Capabilities
- `android-cloud-account`:
  - Expand `Feature-flagged cloud account entry point` so the Settings entry row surfaces `Inactive`, `Active` / `Synced <relative>`, `Syncing…`, and `Sync failed — tap for details` with warning icon and error color when failing.
  - Expand `Local-first account management without automatic sign-in` to require a pre-activation disclosure dialog before **both** `POST /v1/accounts` and local-only `POST /v1/auth/sign-in`.
  - Add `Cloud sync status, actionable failure messages, and manual sync` with immediate manual sync execution and cancellation safety.
  - Add `Account type status and sign-out with local-data disclosure` including best-effort server device revocation with offline local-clear fallback and extra caution for anonymous unlinked accounts.
- `presentation-architecture`:
  - Update `Settings architecture exception is documented` to reflect that Settings has been promoted to standard `features/settings/domain/` Clean Architecture (retiring the D3 exception in `AGENTS.md`).

## Impact

- **Android domain:** New `features/settings/domain/` (`model/`, `repository/`, `usecase/`), `features/backup/domain/usecase/InspectBackupUseCase`, `features/sync/domain/usecase/` (`ObserveSyncStatusUseCase`, `RequestManualSyncUseCase`), and `features/cloud/domain/usecase/` (`SignOutCloudAccountUseCase`, `IsCloudServerConfiguredUseCase`); pure Kotlin only.
- **Android data / DI / sync:** `TodayWidgetRefresher` implements `SettingsWidgetRefresher` (bound in `core/di/RepositoryModule.kt`); `SyncEngineImpl` gains a `CancellationException` guard preventing stuck `STATUS_SYNCING`.
- **Android presentation:** Updates to `features/cloud/presentation/` (`CloudAccountContract`, `CloudAccountViewModel`, `CloudAccountScreen`, `CloudAccountContent`, `CloudAccountDataComponents`, plus `CloudSyncSection`, `CloudAccountDisclosureDialogs`, `CloudSyncFailureFormatter`, `CloudAccountSyncDelegate`, `CloudAccountLifecycleDelegate`) and `features/settings/presentation/` (`SettingsContract`, `SettingsViewModel`, `SettingsBackupDelegate`, `SettingsComponents`, `BackupSection`).
- **Android localization & previews:** New strings/plurals in `app/src/main/res/values/strings.xml` and `app/src/main/res/values-es/strings.xml`; updated `@Preview`s under `app/src/debug/java/com/mandrecode/tempo/features/cloud/presentation/` and `.../features/settings/presentation/`.
- **Docs & tests:** `AGENTS.md` updated to retire D3 exception; new/updated JVM unit tests and Compose UI tests (`CloudAccountContentTest`, `SettingsContentTest`).
- **Unchanged systems:** `:backend`, `api/openapi.yaml`, Room schema (`app/schemas/`), `CloudAccountRepositoryImpl` network contracts, and `FeatureFlag` release values.
- **Originating issue:** #295 (part of epic #275).
