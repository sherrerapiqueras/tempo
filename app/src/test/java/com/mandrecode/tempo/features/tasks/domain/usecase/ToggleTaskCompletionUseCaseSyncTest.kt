package com.mandrecode.tempo.features.tasks.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.Periodicity
import com.mandrecode.tempo.core.domain.model.ScheduleResult
import com.mandrecode.tempo.core.domain.repository.SyncProvenanceStore
import com.mandrecode.tempo.core.domain.usecase.DailyActivityRecorder
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.repository.TaskAttachmentRepository
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import com.mandrecode.tempo.features.tasks.domain.scheduler.TaskReminderScheduler
import com.mandrecode.tempo.features.tasks.domain.util.RecurrenceSpawnIds
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import org.junit.Before
import org.junit.Test

/** Deterministic UUIDv5 spawns and `spawnEpoch` detach semantics (#659). */
class ToggleTaskCompletionUseCaseSyncTest {
    private val dailyActivityRecorder = mockk<DailyActivityRecorder>(relaxed = true)
    private val taskAttachmentRepository = mockk<TaskAttachmentRepository>(relaxed = true)
    private val syncProvenanceStore = mockk<SyncProvenanceStore>(relaxed = true)
    private lateinit var useCase: ToggleTaskCompletionUseCase
    private lateinit var taskRepository: TaskRepository
    private lateinit var taskReminderScheduler: TaskReminderScheduler
    private lateinit var updateTaskUseCase: UpdateTaskUseCase

    @Before
    fun setup() {
        taskRepository = mockk(relaxed = true)
        taskReminderScheduler = mockk(relaxed = true)
        updateTaskUseCase = mockk(relaxed = true)

        coEvery { updateTaskUseCase.invoke(any()) } returns
            UpdateTaskUseCase.Result.Success(ScheduleResult.Skipped)
        coEvery { taskRepository.runInTransaction<Any?>(any()) } coAnswers {
            val block = firstArg<suspend () -> Any?>()
            block()
        }
        coEvery { taskRepository.getTaskById(any()) } returns null
        coEvery { taskRepository.getTaskByUid(any()) } returns null
        coEvery { taskRepository.getMaxSubtaskRank(any()) } returns null
        coEvery { taskRepository.insertTask(any()) } returns 10L

        useCase =
            ToggleTaskCompletionUseCase(
                taskRepository,
                taskReminderScheduler,
                updateTaskUseCase,
                dailyActivityRecorder,
                taskAttachmentRepository,
                syncProvenanceStore,
                mockk(relaxed = true) { coEvery { getRoleForCategoryId(any()) } returns null },
            )
    }

    @Test
    fun `completing periodic task derives deterministic UUIDv5 for next instance and cloned subtasks`() =
        runTest {
            val sourceUid = "550e8400-e29b-41d4-a716-446655440000"
            val subUid = "11111111-1111-4111-8111-111111111111"
            val task =
                Task(
                    id = 1L,
                    uid = sourceUid,
                    spawnEpoch = 2,
                    title = "Recurring",
                    description = "",
                    periodicity = Periodicity.DAILY,
                    reminderDate = LocalDateTime(2030, 6, 15, 10, 0),
                )
            val subtask = Task(id = 2L, uid = subUid, title = "Step", description = "", parentTaskId = 1L)
            val expectedNextUid = RecurrenceSpawnIds.nextOccurrenceUid(sourceUid, spawnEpoch = 2)
            val expectedSubUid = RecurrenceSpawnIds.clonedSubtaskUid(expectedNextUid, subUid)
            val parentSlot = slot<Task>()
            val subtasksSlot = slot<List<Task>>()

            coEvery { taskRepository.getSubtasksSync(1L) } returns listOf(subtask)
            coEvery { taskRepository.getTaskByUid(expectedNextUid) } returns null
            coEvery { taskRepository.insertTask(capture(parentSlot)) } returns 10L
            coEvery { taskRepository.insertTasks(capture(subtasksSlot)) } returns listOf(11L)

            useCase(task)

            assertThat(parentSlot.captured.uid).isEqualTo(expectedNextUid)
            assertThat(parentSlot.captured.spawnEpoch).isEqualTo(0)
            assertThat(subtasksSlot.captured.single().uid).isEqualTo(expectedSubUid)
        }

    @Test
    fun `detaching periodic completion increments spawnEpoch only when spawn already synced`() =
        runTest {
            val sourceUid = "550e8400-e29b-41d4-a716-446655440000"
            val spawnedUid = RecurrenceSpawnIds.nextOccurrenceUid(sourceUid, spawnEpoch = 0)
            val archived =
                Task(
                    id = 1L,
                    uid = sourceUid,
                    spawnEpoch = 0,
                    title = "Archived",
                    description = "",
                    isCompleted = true,
                    completedAt = LocalDateTime(2024, 6, 15, 10, 0),
                    nextInstanceId = 10L,
                )
            coEvery { taskRepository.getTaskById(10L) } returns
                Task(id = 10L, uid = spawnedUid, title = "Next", description = "")
            coEvery { taskRepository.getSubtasksSync(1L) } returns emptyList()
            coEvery { syncProvenanceStore.hasRecordSynced(spawnedUid, "tasks") } returns true

            useCase(archived)

            coVerify { taskRepository.updateTask(match { it.id == 1L && it.spawnEpoch == 1 }) }

            coEvery { syncProvenanceStore.hasRecordSynced(spawnedUid, "tasks") } returns false
            coEvery { syncProvenanceStore.hasTombstoneSynced(spawnedUid, "tasks") } returns false

            useCase(archived)

            coVerify { taskRepository.updateTask(match { it.id == 1L && it.spawnEpoch == 0 }) }
        }

    @Test
    fun `completing periodic task skips completed row at epoch 0 and spawns epoch 1`() =
        runTest {
            val sourceUid = "550e8400-e29b-41d4-a716-446655440000"
            val subUid = "11111111-1111-4111-8111-111111111111"
            val task =
                Task(
                    id = 1L,
                    uid = sourceUid,
                    spawnEpoch = 0,
                    title = "Recurring",
                    description = "",
                    periodicity = Periodicity.DAILY,
                    reminderDate = LocalDateTime(2030, 6, 15, 10, 0),
                )
            val subtask = Task(id = 2L, uid = subUid, title = "Step", description = "", parentTaskId = 1L)
            val epoch0Uid = RecurrenceSpawnIds.nextOccurrenceUid(sourceUid, spawnEpoch = 0)
            val epoch1Uid = RecurrenceSpawnIds.nextOccurrenceUid(sourceUid, spawnEpoch = 1)
            val expectedSubUid = RecurrenceSpawnIds.clonedSubtaskUid(epoch1Uid, subUid)
            val completedEpoch0 =
                task.copy(id = 99L, uid = epoch0Uid, isCompleted = true, periodicity = null)
            val parentSlot = slot<Task>()
            val subtasksSlot = slot<List<Task>>()

            coEvery { taskRepository.getSubtasksSync(1L) } returns listOf(subtask)
            coEvery { taskRepository.getTaskByUid(epoch0Uid) } returns completedEpoch0
            coEvery { taskRepository.getTaskByUid(epoch1Uid) } returns null
            coEvery { taskRepository.insertTask(capture(parentSlot)) } returns 10L
            coEvery { taskRepository.insertTasks(capture(subtasksSlot)) } returns listOf(11L)

            useCase(task)

            assertThat(parentSlot.captured.uid).isEqualTo(epoch1Uid)
            assertThat(subtasksSlot.captured.single().uid).isEqualTo(expectedSubUid)
            coVerify { taskRepository.updateTask(match { it.id == 1L && it.spawnEpoch == 1 }) }
            coVerify(exactly = 0) { taskReminderScheduler.schedule(match { it.id == 99L }) }
        }

    @Test
    fun `completing periodic task skips synced tombstone at epoch 0 and spawns epoch 1`() =
        runTest {
            val sourceUid = "550e8400-e29b-41d4-a716-446655440000"
            val task =
                Task(
                    id = 1L,
                    uid = sourceUid,
                    spawnEpoch = 0,
                    title = "Recurring",
                    description = "",
                    periodicity = Periodicity.DAILY,
                    reminderDate = LocalDateTime(2030, 6, 15, 10, 0),
                )
            val epoch0Uid = RecurrenceSpawnIds.nextOccurrenceUid(sourceUid, spawnEpoch = 0)
            val epoch1Uid = RecurrenceSpawnIds.nextOccurrenceUid(sourceUid, spawnEpoch = 1)
            val parentSlot = slot<Task>()

            coEvery { taskRepository.getSubtasksSync(1L) } returns emptyList()
            coEvery { taskRepository.getTaskByUid(epoch0Uid) } returns null
            coEvery { syncProvenanceStore.hasTombstoneSynced(epoch0Uid, "tasks") } returns true
            coEvery { taskRepository.getTaskByUid(epoch1Uid) } returns null
            coEvery { syncProvenanceStore.hasTombstoneSynced(epoch1Uid, "tasks") } returns false
            coEvery { taskRepository.insertTask(capture(parentSlot)) } returns 10L

            useCase(task)

            assertThat(parentSlot.captured.uid).isEqualTo(epoch1Uid)
            coVerify { taskRepository.updateTask(match { it.id == 1L && it.spawnEpoch == 1 }) }
        }

    @Test
    fun `detaching periodic completion reads freshest task before incrementing spawnEpoch`() =
        runTest {
            val sourceUid = "550e8400-e29b-41d4-a716-446655440000"
            val staleUiSnapshot =
                Task(
                    id = 1L,
                    uid = sourceUid,
                    spawnEpoch = 0,
                    title = "Archived",
                    description = "",
                    isCompleted = true,
                    completedAt = LocalDateTime(2024, 6, 15, 10, 0),
                    nextInstanceId = 10L,
                )
            val persisted = staleUiSnapshot.copy(spawnEpoch = 2)
            val epoch2Uid = RecurrenceSpawnIds.nextOccurrenceUid(sourceUid, spawnEpoch = 2)

            coEvery { taskRepository.getTaskById(1L) } returns persisted
            coEvery { taskRepository.getTaskById(10L) } returns
                Task(id = 10L, uid = epoch2Uid, title = "Next", description = "")
            coEvery { taskRepository.getSubtasksSync(1L) } returns emptyList()
            coEvery { syncProvenanceStore.hasRecordSynced(epoch2Uid, "tasks") } returns true

            useCase(staleUiSnapshot)

            coVerify { taskRepository.updateTask(match { it.id == 1L && it.spawnEpoch == 3 }) }
        }
}
