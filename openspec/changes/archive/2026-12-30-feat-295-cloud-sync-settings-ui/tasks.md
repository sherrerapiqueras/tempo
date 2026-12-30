# Tasks

## 1. Settings Promotion to Clean Architecture & Doc Update

- [x] 1.1 Create `features/settings/domain/` (`SettingsModels.kt`, `SettingsWidgetRefresher.kt`, `ObserveSettingsPreferencesUseCase`, `ObserveSettingsCloudSummaryUseCase`, `UpdateThemeSettingsUseCase`, `UpdateFocusDefaultsUseCase`, `UpdateMissedReminderSettingsUseCase`, `UpdateVacationModeUseCase`) and `features/backup/domain/usecase/InspectBackupUseCase`; have `TodayWidgetRefresher` implement `SettingsWidgetRefresher` (bound in `core/di/RepositoryModule.kt`); verify pure-Kotlin imports (zero `android.*` / `java.time`).
- [x] 1.2 Refactor `SettingsContract.UiState` (`cloudSummary: SettingsCloudSummary` with derived `isCloudAccountAvailable`/`isCloudAccountActive`), `SettingsBackupDelegate`, and `SettingsViewModel` onto the new domain use cases, update `AGENTS.md` to retire the D3 thin exception, and update all `SettingsContract.UiState` call sites.
- [x] 1.3 Add unit tests under `features/settings/domain/usecase/` for every new Settings use case and update `SettingsViewModelTest`, `SettingsViewModelVacationModeTest`, and `SettingsViewModelCloudAccountTest`; verify with `./gradlew testDebugUnitTest --tests "*Settings*"`.

## 2. Cloud & Sync Domain Use Cases and Cancellation Guard

- [x] 2.1 Add pure-Kotlin use cases `ObserveSyncStatusUseCase`, `RequestManualSyncUseCase` (`features/sync/domain/usecase/`), `SignOutCloudAccountUseCase` (best-effort 3 s `revokeDevice` + guaranteed `clearCloudAccount()`), and `IsCloudServerConfiguredUseCase` (`features/cloud/domain/usecase/`), plus a `CancellationException` guard in `SyncEngineImpl` so `STATUS_SYNCING` never sticks if cancelled mid-flight.
- [x] 2.2 Add unit tests for `ObserveSyncStatusUseCase`, `RequestManualSyncUseCase`, `IsCloudServerConfiguredUseCase`, `SignOutCloudAccountUseCase` (online revoke, revoke failure, timeout, already signed out, outer cancellation), and `SyncEngineImplEdgeCasesTest` cancellation reset branches; verify with `./gradlew testDebugUnitTest --tests "*Sync*" --tests "*SignOutCloudAccountUseCase*" --tests "*IsCloudServerConfiguredUseCase*"`.

## 3. Localization

- [x] 3.1 Add all new English strings and plurals (Settings entry row states, pre-activation disclosure + EU non-E2EE note + Privacy Policy link, Sync section + pending-changes plural + server-unconfigured notice + actionable failure messages for every `SyncFailureKind` / known `errorCode`, Account type labels, Cloud data & session section, and Sign-out confirmation bullets including anonymous unlinked warning) to `app/src/main/res/values/strings.xml` and matching Spanish entries to `app/src/main/res/values-es/strings.xml`; verify zero missing or extra translations with `./gradlew lintDebug`.

## 4. Cloud Account Contract, ViewModel & Focused Collaborators

- [x] 4.1 Extend `CloudAccountContract` (`PendingActivationAction`, sync state, `isServerConfigured`, disclosure/sign-out dialogs, `OpenPrivacyPolicy` effect) and extract `CloudSyncFailureFormatter`, `CloudAccountSyncDelegate`, and `CloudAccountLifecycleDelegate` under `features/cloud/presentation/`, keeping `CloudAccountViewModel`'s public API stable while gating both `CreateAccountClicked` and `SignInWithGoogleClicked` behind pre-activation disclosure when `account == null`.
- [x] 4.2 Add `CloudSyncFailureFormatterTest` and update/expand `CloudAccountViewModelTest` covering pre-activation disclosure on both anonymous creation and Google sign-in, cancel sending zero requests, confirm proceeding, sync status updates, direct manual `Sync now` (guarded while syncing/busy/unconfigured), sign-out confirm/cancel, and state resets when account becomes null; verify with `./gradlew testDebugUnitTest --tests "*CloudAccount*" --tests "*CloudSyncFailure*"`.

## 5. Compose UI, Settings Entry Row, Previews & UI Tests

- [x] 5.1 Add optional `iconTint` and `subtitleColor` parameters to `SettingsItem` in `SettingsComponents.kt` and update `BackupSection.kt` + `cloudAccountEntry` to render `Inactive`, `Active` / `Synced <relative>`, `Syncing…`, and `Sync failed — tap for details` (warning icon + error tint).
- [x] 5.2 Implement `CloudSyncSection.kt`, `CloudAccountDisclosureDialogs.kt`, update `CloudAccountDataComponents.kt`, `CloudAccountContent.kt` (strict 4-section order: Sync, Account with Account type, Account recovery, Cloud data & session with Export / neutral Sign out / destructive Delete), and handle `UiEffect.OpenPrivacyPolicy` in `CloudAccountScreen.kt`; verify compilation with `./gradlew compileDebugKotlin`.
- [x] 5.3 Update Light/Dark `@Preview`s exclusively under `app/src/debug/java/com/mandrecode/tempo/features/cloud/presentation/CloudAccountContentPreviews.kt` and `.../features/settings/presentation/BackupSectionPreviews.kt` covering all new states and dialogs (zero `@Preview` in `src/main/`).
- [x] 5.4 Expand `CloudAccountContentTest.kt` and `SettingsContentTest.kt` covering pre-activation disclosure (bullets, Privacy Policy, confirm, cancel), Sync section (`IDLE` with last sync, `SYNCING` disabled, `FAILED` preserving last success + actionable error + retry click, pending changes, unconfigured server), Account type (anonymous vs linked), Sign-out dialog (local data intact + anonymous extra warning vs linked + confirm), and Settings entry row states.

## 6. Integration Verification & Static Analysis

- [x] 6.1 Run `./gradlew ktlintFormat && ./gradlew ktlintCheck :app:detekt lintDebug` — confirm zero violations, `:app` detekt baseline count ≤ 155, and zero `MissingTranslation` / `ExtraTranslation`.
- [x] 6.2 Run `./gradlew testDebugUnitTest koverVerifyDebug validateDebugScreenshotTest` (passed unit tests & Kover: sync engine LINE=96.53%, BRANCH=80.52%; local macOS `validateDebugScreenshotTest` reported the known unrelated 1px/font anti-aliasing diffs on 6 `Docked*` previews from `0369e613` — references intentionally untouched, relying on Linux CI).
- [x] 6.3 Run instrumented UI tests on Pixel 10 AVD (`CloudAccountContentTest` and `SettingsContentTest`), verify all pass, and stop the AVD.
- [x] 6.4 Run `openspec validate feat-295-cloud-sync-settings-ui` and verify `git status` / `git diff --stat` contain no unintended changes to `:backend`, `api/openapi.yaml`, `app/schemas/`, or `FeatureFlag` release values.

## Workflow follow-up

- Run the PR review loop against `main` (`AGENTS.md` → Review Loop), fix any real findings, re-run affected checks, and verify all CI checks are green.
- Update this checklist and archive `feat-295-cloud-sync-settings-ui` with `openspec-archive-change` in the same PR before the final green CI run.
