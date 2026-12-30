# Tasks

## 1. Domain Ordering & Unit Tests

- [x] 1.1 Update `app/src/main/java/com/mandrecode/tempo/features/tasks/domain/usecase/GetUndatedTasksUseCase.kt` (`withCategories`) to define reusable private comparators (`UNDATED_TASK_COMPARATOR` sorting by `priority?.sortOrder` with `nullsLast()`, then `rank`, `uid`, `id`; and `SUBTASK_COMPARATOR` sorting by `rank`, `uid`, `id`) and apply them to top-level rows and subtasks respectively; verify the domain file has zero `android.*` imports and compiles cleanly.
- [x] 1.2 Update `app/src/test/java/com/mandrecode/tempo/features/tasks/domain/usecase/GetUndatedTasksUseCaseTest.kt` (extending the `task(...)` helper with `priority: Priority? = null`) to cover priority ordering (`HIGH` → `MEDIUM` → `LOW` → `null`), tie-breaking by `rank`/`uid`/`id` within the same priority and among unprioritized tasks, `pinnedTo` preserving priority order across live priority updates, and subtasks retaining manual rank order regardless of subtask priority; verify `./gradlew :app:testDebugUnitTest --tests "com.mandrecode.tempo.features.tasks.domain.usecase.GetUndatedTasksUseCaseTest"` passes.
- [x] 1.3 Add a test in `app/src/test/java/com/mandrecode/tempo/features/focus/presentation/FocusPlanSheetViewModelTest.kt` verifying that planning and unplanning a task preserves the priority-sorted order in `planSheet.unplanned`; verify `./gradlew :app:testDebugUnitTest --tests "com.mandrecode.tempo.features.focus.presentation.FocusPlanSheetViewModelTest"` passes.

## 2. Preview Fixture Consistency

- [x] 2.1 Review and update `app/src/debug/java/com/mandrecode/tempo/features/focus/presentation/components/PlanTasksSheetPreviews.kt` if needed so sample rows reflect priority-first order (note: `PlanTasksSheet` has no screenshot tests); verify debug compilation succeeds via `./gradlew :app:compileDebugKotlin`.

## 3. Verification

- [x] 3.1 Run `openspec validate feat-702-sort-plan-sheet-by-priority` and verify zero errors or warnings.
- [x] 3.2 Run `./gradlew ktlintFormat` and then `./gradlew :app:ktlintCheck :app:detekt :app:testDebugUnitTest :app:koverVerifyDebug :app:compileDebugAndroidTestKotlin` and verify all checks pass without growing `app/detekt-baseline.xml` (155 max).

## Workflow follow-up

- Archive `feat-702-sort-plan-sheet-by-priority` with `openspec-archive-change` (syncing its delta spec into `openspec/specs/task-only-focus/spec.md`) in the same PR after verification passes, and confirm `openspec validate --specs` passes.
