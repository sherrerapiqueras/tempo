package com.mandrecode.tempo.features.tasks.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.core.domain.model.ScheduleResult
import com.mandrecode.tempo.features.tasks.domain.model.DraftSubtask
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.model.TaskAttachment
import com.mandrecode.tempo.features.tasks.domain.repository.TaskAttachmentRepository
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import com.mandrecode.tempo.features.tasks.domain.scheduler.TaskReminderScheduler
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import org.junit.Before
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant

class CreateTaskWithSubtasksUseCaseTest {
    private lateinit var taskRepository: TaskRepository
    private lateinit var taskAttachmentRepository: TaskAttachmentRepository
    private lateinit var taskReminderScheduler: TaskReminderScheduler
    private lateinit var clock: Clock
    private lateinit var useCase: CreateTaskWithSubtasksUseCase

    private val parentAttachment =
        TaskAttachment(displayName = "spec.pdf", mimeType = "application/pdf", storedName = "s1.pdf", sizeBytes = 100)
    private val subtaskAttachment =
        TaskAttachment(displayName = "img.png", mimeType = "image/png", storedName = "s2.png", sizeBytes = 200)
    private val parentReminder = LocalDateTime(2027, 1, 10, 9, 0)
    private val subtaskReminder = LocalDateTime(2027, 1, 11, 14, 30)

    @Before
    fun setup() {
        taskRepository = mockk(relaxed = true)
        taskAttachmentRepository = mockk(relaxed = true)
        taskReminderScheduler = mockk(relaxed = true)
        clock =
            object : Clock {
                override fun now(): Instant = Instant.parse("2026-12-28T10:00:00Z")
            }
        coEvery { taskRepository.getMaxRank(any()) } returns null
        coEvery { taskRepository.getMaxSubtaskRank(any()) } returns null
        coEvery { taskRepository.runInTransaction(any<suspend () -> Any?>()) } coAnswers {
            @Suppress("UNCHECKED_CAST")
            (firstArg<suspend () -> Any?>()).invoke()
        }
        useCase =
            CreateTaskWithSubtasksUseCase(
                taskRepository = taskRepository,
                taskAttachmentRepository = taskAttachmentRepository,
                taskReminderScheduler = taskReminderScheduler,
                clock = clock,
                categorySharingRepository =
                    mockk(relaxed = true) { coEvery { getRoleForCategoryId(any()) } returns null },
            )
    }

    @Test
    fun `inserts parent, subtasks, and attachments atomically then schedules reminders outside transaction`() =
        runTest {
            val expectedSchedule = ScheduleResult.Success(parentReminder)
            stubTreeInsert(expectedSchedule)

            val result =
                useCase(
                    parentTask =
                        Task(
                            title = "  Launch v2  ",
                            description = "  Ship it  ",
                            categoryId = 3L,
                            reminderDate = parentReminder,
                        ),
                    parentPendingAttachments = listOf(parentAttachment),
                    draftSubtasks = sampleDraftSubtasks(),
                )

            val success = result as CreateTaskWithSubtasksUseCase.Result.Success
            assertThat(success.parentTaskId).isEqualTo(100L)
            assertThat(success.scheduleResult).isEqualTo(expectedSchedule)
            verifyAtomicInsertAndSchedule()
        }

    @Test
    fun `does not schedule reminders when transaction throws`() =
        runTest {
            coEvery { taskRepository.insertTask(match { it.parentTaskId == null }) } returns 10L
            coEvery { taskRepository.insertTask(match { it.parentTaskId == 10L }) } throws IllegalStateException("boom")

            val result =
                runCatching {
                    useCase(
                        parentTask =
                            Task(
                                title = "Parent",
                                description = "",
                                categoryId = 1L,
                                reminderDate = parentReminder,
                            ),
                        parentPendingAttachments = emptyList(),
                        draftSubtasks = listOf(DraftSubtask(title = "Child")),
                    )
                }

            assertThat(result.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
            coVerify(exactly = 0) { taskReminderScheduler.schedule(any()) }
        }

    @Test
    fun `returns validation error when a draft subtask title is blank`() =
        runTest {
            val result =
                useCase(
                    parentTask = Task(title = "Valid parent", description = "", categoryId = 1L),
                    parentPendingAttachments = emptyList(),
                    draftSubtasks = listOf(DraftSubtask(title = "   ")),
                )

            assertThat(result).isEqualTo(
                CreateTaskWithSubtasksUseCase.Result.ValidationError(
                    CreateTaskUseCase.ValidationErrorType.TITLE_EMPTY,
                ),
            )
            coVerify(exactly = 0) { taskRepository.runInTransaction<Any>(any()) }
        }

    private fun stubTreeInsert(expectedSchedule: ScheduleResult) {
        coEvery { taskRepository.getMaxRank(3L) } returns "a4"
        coEvery { taskRepository.insertTask(match { it.parentTaskId == null }) } returns 100L
        coEvery { taskRepository.insertTask(match { it.parentTaskId == 100L && it.rank == "a0" }) } returns 101L
        coEvery { taskRepository.insertTask(match { it.parentTaskId == 100L && it.rank == "a1" }) } returns 102L
        coEvery { taskReminderScheduler.schedule(any()) } returns expectedSchedule
    }

    private fun sampleDraftSubtasks() =
        listOf(
            DraftSubtask(
                title = "  First step  ",
                priority = Priority.HIGH,
                reminderDate = subtaskReminder,
                pendingAttachments = listOf(subtaskAttachment),
            ),
            DraftSubtask(title = "Second step", isCompleted = true, reminderDate = subtaskReminder),
        )

    private fun verifyAtomicInsertAndSchedule() {
        coVerifyOrder {
            taskRepository.runInTransaction<Any>(any())
            taskRepository.insertTask(
                match { it.title == "Launch v2" && it.description == "Ship it" && it.rank > "a4" },
            )
            taskAttachmentRepository.attach(listOf(parentAttachment), 100L)
            taskRepository.insertTask(
                match {
                    it.title == "First step" &&
                        it.parentTaskId == 100L &&
                        it.categoryId == 3L &&
                        it.rank == "a0" &&
                        it.sectionId == null
                },
            )
            taskAttachmentRepository.attach(listOf(subtaskAttachment), 101L)
            taskRepository.insertTask(
                match {
                    it.title == "Second step" &&
                        it.parentTaskId == 100L &&
                        it.categoryId == 3L &&
                        it.rank == "a1" &&
                        it.isCompleted &&
                        it.completedAt != null
                },
            )
            taskReminderScheduler.schedule(match { it.id == 100L })
            taskReminderScheduler.schedule(match { it.id == 101L })
        }
        // Completed draft subtask reminder must NOT be scheduled.
        coVerify(exactly = 0) { taskReminderScheduler.schedule(match { it.id == 102L }) }
    }
}
