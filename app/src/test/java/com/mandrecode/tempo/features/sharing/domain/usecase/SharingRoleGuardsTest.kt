package com.mandrecode.tempo.features.sharing.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.sharing.domain.model.CategoryRole
import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.model.TaskSection
import com.mandrecode.tempo.features.tasks.domain.repository.TaskAttachmentRepository
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import com.mandrecode.tempo.features.tasks.domain.repository.TaskSectionRepository
import com.mandrecode.tempo.features.tasks.domain.scheduler.TaskReminderScheduler
import com.mandrecode.tempo.features.tasks.domain.usecase.CreateTaskSectionUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.CreateTaskUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.CreateTaskWithSubtasksUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.DeleteCompletedTasksUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.DeleteTaskSectionUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.DeleteTaskUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.MoveTaskToSectionUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.RenameTaskSectionUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.ReorderTaskSectionsUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.ReorderTasksUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.ToggleTaskCompletionUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.UpdateTaskUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Clock

class SharingRoleGuardsTest {
    private val taskRepository = mockk<TaskRepository>(relaxed = true)
    private val taskAttachmentRepository = mockk<TaskAttachmentRepository>(relaxed = true)
    private val taskReminderScheduler = mockk<TaskReminderScheduler>(relaxed = true)
    private val sectionRepository = mockk<TaskSectionRepository>(relaxed = true)
    private val sharingRepository = mockk<CategorySharingRepository>(relaxed = true)

    private val sharedTask =
        Task(id = 1L, title = "Milk", description = "", categoryId = 10L)
    private val sharedSection =
        TaskSection(id = 5L, categoryId = 10L, name = "Aisle 1", rank = "a0")

    @Test
    fun viewerRole_isRejectedByAllTaskWriteUseCases() =
        runTest {
            coEvery { sharingRepository.getRoleForCategoryId(10L) } returns CategoryRole.VIEWER
            val updateUseCase = UpdateTaskUseCase(taskRepository, taskReminderScheduler, sharingRepository)
            val createUseCase = CreateTaskUseCase(taskRepository, taskReminderScheduler, sharingRepository)
            val createWithSubtasksUseCase =
                CreateTaskWithSubtasksUseCase(
                    taskRepository,
                    taskAttachmentRepository,
                    taskReminderScheduler,
                    Clock.System,
                    sharingRepository,
                )
            val deleteUseCase = DeleteTaskUseCase(taskRepository, taskReminderScheduler, sharingRepository)
            val deleteCompletedUseCase =
                DeleteCompletedTasksUseCase(taskRepository, taskReminderScheduler, sharingRepository)
            val toggleUseCase =
                ToggleTaskCompletionUseCase(
                    taskRepository,
                    taskReminderScheduler,
                    updateUseCase,
                    mockk(relaxed = true),
                    taskAttachmentRepository,
                    mockk(relaxed = true),
                    sharingRepository,
                )

            assertThat(createUseCase(sharedTask)).isEqualTo(CreateTaskUseCase.Result.Forbidden)
            assertThat(updateUseCase(sharedTask)).isEqualTo(UpdateTaskUseCase.Result.Forbidden)
            assertThat(createWithSubtasksUseCase(sharedTask, emptyList(), emptyList()))
                .isEqualTo(CreateTaskWithSubtasksUseCase.Result.Forbidden)
            assertThat(deleteUseCase(sharedTask).tasks).isEmpty()
            assertThat(deleteCompletedUseCase(10L).tasks).isEmpty()
            assertThat(toggleUseCase(sharedTask)).isEqualTo(ToggleTaskCompletionUseCase.Result.Forbidden)

            coVerify(exactly = 0) { taskRepository.insertTask(any()) }
            coVerify(exactly = 0) { taskRepository.updateTask(any()) }
            coVerify(exactly = 0) { taskRepository.deleteTaskWithSnapshot(any()) }
            coVerify(exactly = 0) { taskRepository.deleteCompletedTasksWithSnapshot(any()) }
        }

    @Test
    fun viewerRole_isRejectedByAllSectionWriteUseCases() =
        runTest {
            coEvery { sharingRepository.getRoleForCategoryId(10L) } returns CategoryRole.VIEWER
            coEvery { sectionRepository.getSectionById(5L) } returns sharedSection
            val createSection = CreateTaskSectionUseCase(sectionRepository, sharingRepository)
            val renameSection = RenameTaskSectionUseCase(sectionRepository, sharingRepository)
            val deleteSection = DeleteTaskSectionUseCase(sectionRepository, sharingRepository)
            val reorderTasks = ReorderTasksUseCase(taskRepository, sharingRepository)
            val reorderSections = ReorderTaskSectionsUseCase(sectionRepository, sharingRepository)
            val moveTaskToSection = MoveTaskToSectionUseCase(sectionRepository, taskRepository, sharingRepository)
            coEvery { taskRepository.getTaskById(sharedTask.id) } returns sharedTask

            assertThat(createSection(10L, "Dairy")).isEqualTo(CreateTaskSectionUseCase.Result.Forbidden)
            assertThat(renameSection(5L, "Frozen")).isEqualTo(RenameTaskSectionUseCase.Result.Forbidden)
            assertThat(deleteSection(5L)).isNull()
            reorderTasks(0, 1, listOf(sharedTask, sharedTask.copy(id = 2L, rank = "a1")))
            reorderSections(0, 1, listOf(sharedSection, sharedSection.copy(id = 6L, rank = "a1")))
            assertThat(moveTaskToSection(sharedTask.id, sharedSection.id, 0)).isFalse()

            coVerify(exactly = 0) { sectionRepository.createSection(any(), any(), any()) }
            coVerify(exactly = 0) { sectionRepository.renameSection(any(), any()) }
            coVerify(exactly = 0) { sectionRepository.deleteSectionWithSnapshot(any()) }
            coVerify(exactly = 0) { taskRepository.updateTaskRank(any(), any()) }
            coVerify(exactly = 0) { taskRepository.updateTasks(any()) }
            coVerify(exactly = 0) { sectionRepository.updateRank(any(), any()) }
            coVerify(exactly = 0) { sectionRepository.updateRanks(any()) }
            coVerify(exactly = 0) { sectionRepository.moveTaskToSection(any(), any(), any()) }
        }

    @Test
    fun editorOwnerAndPrivate_canWriteTasksAndSections() =
        runTest {
            coEvery { sectionRepository.getSectionById(5L) } returns sharedSection
            coEvery { sectionRepository.getSectionsByCategory(10L) } returns listOf(sharedSection)
            coEvery { sectionRepository.createSection(any(), any(), any()) } returns 99L
            coEvery { taskRepository.getMaxRank(any()) } returns null
            coEvery { taskRepository.getTaskById(sharedTask.id) } returns sharedTask
            coEvery { taskRepository.insertTask(any()) } returns 77L

            val createTask = CreateTaskUseCase(taskRepository, taskReminderScheduler, sharingRepository)
            val updateTask = UpdateTaskUseCase(taskRepository, taskReminderScheduler, sharingRepository)
            val createSection = CreateTaskSectionUseCase(sectionRepository, sharingRepository)
            val renameSection = RenameTaskSectionUseCase(sectionRepository, sharingRepository)

            listOf(CategoryRole.OWNER, CategoryRole.EDITOR, null).forEach { role ->
                coEvery { sharingRepository.getRoleForCategoryId(10L) } returns role

                assertThat(createTask(sharedTask)).isInstanceOf(CreateTaskUseCase.Result.Success::class.java)
                assertThat(updateTask(sharedTask)).isInstanceOf(UpdateTaskUseCase.Result.Success::class.java)
                assertThat(createSection(10L, "Produce"))
                    .isInstanceOf(CreateTaskSectionUseCase.Result.Success::class.java)
                assertThat(renameSection(5L, "Bakery")).isEqualTo(RenameTaskSectionUseCase.Result.Success)
            }
        }
}
