# Tasks

## 1. Room Schema Indices & Migration (v17 → v18)

- [x] 1.1 Add `@Index` annotations to `TaskEntity`, `HabitEntity`, and `HabitChainEntity`, add `MIGRATION_17_18`, bump `TempoDatabase.version` to 18, rewrite `OrphanedAttachmentRowsCallback` and `TaskDao.getActiveTopLevelTasksInSection` to `NOT EXISTS`, and verify `./gradlew kspDebugKotlin` exports `18.json`
- [x] 1.2 Add `migrate17To18_addsPerformanceIndicesAndPreservesRows` to `MigrationTest.kt` and update `OrphanedAttachmentRowsCallbackTest` if needed, verifying the test compiles

## 2. DAOs & Repositories Optimization

- [x] 2.1 Add `HabitDao.updateHabitCompletionAndHistory` and batch DAO methods (`insertCategories`, `insertSections`, `getSectionsByIds`, `insertHabits`, `insertHabitChains`, `getHabitChainsByIds`, `insertAll` on `SavedSessionDao`) and update `HabitRepositoryImpl.toggleHabitCompletion` to use a single update and a single `getHabitChainsWithMembersByIds` query; verify `HabitRepositoryTest` passes
- [x] 2.2 Inject `@IoDispatcher` and add `.distinctUntilChanged()` + `.flowOn(ioDispatcher)` to repository Flows (`TaskRepositoryImpl`, `CategoryRepositoryImpl`, `TaskSectionRepositoryImpl`, `TaskAttachmentRepositoryImpl`, `HabitRepositoryImpl`, `HabitChainRepositoryImpl`, `SavedSessionRepositoryImpl`, `DailyFocusActivityRepositoryImpl`) and use single-pass mapping in `TaskRepositoryImpl.getAllTasks()`; verify repository unit tests and androidTest constructors compile
- [x] 2.3 Wrap `HabitChainRepositoryImpl.insertHabitChain` in `database.withTransaction`, skip unchanged `sortOrder` writes in `TaskSectionRepositoryImpl.createSection`, and batch pre-fetch/insert in undo/restore paths (`TaskRepositoryImpl`, `CategoryRepositoryImpl`, `HabitRepositoryImpl`, `HabitChainRepositoryImpl`); verify unit tests pass

## 3. Backup Parsing, Preferences Caching & HTTP Buffering

- [x] 3.1 Eliminate triple JSON parse in `BackupContentParser` / `BackupRepositoryImpl`, reuse companion `Json`, batch inserts in `replaceDatabase` / `merge`, and pass local tasks into `insertMergedTasks`; verify backup unit tests pass
- [x] 3.2 Short-circuit `FocusSessionRepositoryImpl.focusOn` via `focusTodayFlow.value`, cache parsed map in `ActiveLiveActivityPreferencesImpl`, switch `OnboardingPreferencesRepositoryImpl.setCompleted()` to `apply()`, and pre-size `ByteArrayOutputStream` in `CloudAccountApiClient.readTextCapped`; verify relevant unit tests pass

## 4. Verification

- [x] 4.1 Run `openspec validate perf-room-queries-and-repositories` and confirm valid
- [x] 4.2 Run `./gradlew ktlintFormat && ./gradlew :app:ktlintCheck :app:detekt kspDebugKotlin testDebugUnitTest koverVerifyDebug` and verify detekt baseline count <= 155

## Workflow follow-up

- Archive the change with `openspec-archive-change` in the same PR after verification succeeds.
- Push branch and open PR targeting `main`.
