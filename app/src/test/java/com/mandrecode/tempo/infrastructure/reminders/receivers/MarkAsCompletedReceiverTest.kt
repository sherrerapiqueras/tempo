package com.mandrecode.tempo.infrastructure.reminders.receivers

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.sharing.domain.model.CategoryRole
import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import com.mandrecode.tempo.features.tasks.domain.usecase.ToggleTaskCompletionUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MarkAsCompletedReceiverTest {
    private val taskRepository = mockk<TaskRepository>(relaxed = true)
    private val toggleTaskCompletionUseCase = mockk<ToggleTaskCompletionUseCase>(relaxed = true)
    private val categorySharingRepository = mockk<CategorySharingRepository>(relaxed = true)

    private fun createReceiver() =
        MarkAsCompletedReceiver().apply {
            taskRepository = this@MarkAsCompletedReceiverTest.taskRepository
            toggleTaskCompletionUseCase = this@MarkAsCompletedReceiverTest.toggleTaskCompletionUseCase
            categorySharingRepository = this@MarkAsCompletedReceiverTest.categorySharingRepository
        }

    private fun task() =
        Task(
            id = 42L,
            title = "Shared task",
            description = "",
            categoryId = 7L,
            isCompleted = false,
        )

    @Test
    fun `blocks completion for viewer role`() =
        runTest {
            coEvery { taskRepository.getTaskById(42L) } returns task()
            coEvery { categorySharingRepository.getRoleForCategoryId(7L) } returns CategoryRole.VIEWER

            val completed = createReceiver().completeTaskIfAllowed(42L, null)

            assertThat(completed).isFalse()
            coVerify(exactly = 0) { toggleTaskCompletionUseCase(any()) }
        }

    @Test
    fun `allows completion for editor owner and private categories`() =
        runTest {
            val activeTask = task()
            coEvery { taskRepository.getTaskById(42L) } returns activeTask

            listOf(CategoryRole.OWNER, CategoryRole.EDITOR, null).forEach { role ->
                coEvery { categorySharingRepository.getRoleForCategoryId(7L) } returns role

                val completed = createReceiver().completeTaskIfAllowed(42L, null)

                assertThat(completed).isTrue()
            }

            coVerify(exactly = 3) { toggleTaskCompletionUseCase(activeTask) }
        }
}
