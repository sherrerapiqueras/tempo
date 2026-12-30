# Tasks: Category Ownership & Membership Model (#298)

## 1. Documentation & Spec Alignment

- [x] 1.1 Document settled epic #9 design decisions in `docs/design/shared-lists.md` and link them from `docs/design/sync-boundary.md` (verify files exist and match GitHub issue comments on #9, #298-#301)
- [x] 1.2 Create OpenSpec artifacts (`proposal.md`, `specs/`, `design.md`, `tasks.md`) and verify `openspec validate feat-298-category-ownership-membership` passes

## 2. Backend (`:backend`) Sharing Slice & V6 Migration

- [x] 2.1 Add `V6__add_sharing_membership_functions.sql` with single-owner partial unique index and `SECURITY DEFINER` helpers (claim, list, count, update role, remove, leave, unshare purge, delete-account cleanup/transfer, merge memberships)
- [x] 2.2 Implement `features/sharing/` domain models, repository interface, `PostgresSharingRepository`, OpenAPI DTOs, `SharingRateLimiters`, `SharingService`, `SharingAccountParticipants`, and `SharingRoutes`; wire in `AppDependencies.kt` and `core/http/Plugins.kt`
- [x] 2.3 Add backend unit tests (`SharingServiceTest`, `SharingRoutesTest`), OpenAPI contract tests (`SharingRoutesContractTest`), and PostgreSQL Testcontainers integration tests (`SharingPostgresIntegrationTest`) covering non-member isolation, Inbox rejection, role matrix, unshare, deletion transfer/purge, merge highest role, and export
- [x] 2.4 Verify `./gradlew :backend:ktlintCheck :backend:detekt :backend:build :backend:koverVerify` passes

## 3. Android (`:app`) Sync Engine Updates & Sharing Slice

- [x] 3.1 Update `SyncLocalApplier` and `SyncRecordApplier` so membership loss deletes local shared rows without tombstones (cancelling reminders post-commit, Inbox default fallback) and non-owner local category `rank` is preserved on pull; add/update sync unit tests
- [x] 3.2 Add `features/sharing/` (`domain/` + `data/`) with `CategoryRole`, `ShareableRole`, `CategorySharingRepository`, `SharingApiClient`, DTOs, use cases (Inbox rejection), and DI binding in `core/di/RepositoryModule.kt`
- [x] 3.3 Add `SharingClientContractTest` validating client requests/DTOs against `api/openapi.yaml` and unit tests for `CategorySharingRepositoryImpl` and sharing use cases

## 4. Android Role Enforcement, Retention Exclusion, Reminders & UI Guards

- [x] 4.1 Exclude shared categories from `TaskDao.getCompletedTopLevelTaskIdsAtOrBefore` and add unit tests confirming shared expired completed tasks are preserved
- [x] 4.2 Omit *"Mark as completed"* notification action for `VIEWER` in `TaskReminderNotifier`, `TaskReminderReceiver`, and `MissedReminderCatchUpReceiver`, and guard `MarkAsCompletedReceiver` by role; add unit tests
- [x] 4.3 Add role guards in category/task/section write use cases (`UpdateCategoryUseCase`, `DeleteCategoryUseCase`, `SetDefaultCategoryUseCase`, task/section writes) and unit tests
- [x] 4.4 Wire `categoryRoles` into `TasksContract`/`TasksViewModel`, restrict `CategoryChipRow` and viewer write affordances, add reinforced shared-category `DeleteCategoryDialog` without Undo, handle pull-deleted open sheets with Snackbar, and localize all new strings in `values/strings.xml` and `values-es/strings.xml`

## 5. Final Verification

- [x] 5.1 Run `./gradlew :backend:ktlintFormat :app:ktlintFormat` and verify `./gradlew :backend:ktlintCheck :backend:detekt :backend:build :backend:koverVerify`
- [x] 5.2 Verify `./gradlew :app:ktlintCheck :app:detekt :app:lintDebug :app:testDebugUnitTest :app:koverVerifyDebug :app:validateDebugScreenshotTest`
- [x] 5.3 Verify `npx --yes @redocly/cli@2.99.0 lint api/openapi.yaml --config=api/redocly.yaml` and `openspec validate feat-298-category-ownership-membership`
