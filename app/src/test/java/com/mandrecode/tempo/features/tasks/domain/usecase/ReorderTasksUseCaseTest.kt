package com.mandrecode.tempo.features.tasks.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.util.FractionalRank
import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

class ReorderTasksUseCaseTest {
    private lateinit var useCase: ReorderTasksUseCase
    private lateinit var taskRepository: TaskRepository
    private lateinit var categorySharingRepository: CategorySharingRepository

    @Before
    fun setup() {
        taskRepository = mockk(relaxed = true)
        categorySharingRepository = mockk(relaxed = true)
        coEvery { categorySharingRepository.getRoleForCategoryId(any()) } returns null
        useCase = ReorderTasksUseCase(taskRepository, categorySharingRepository)
    }

    @Test
    fun `reordering a task updates only the moved row with a midpoint rank`() =
        runTest {
            val tasks =
                listOf(
                    task(id = 1L, rank = "a0"),
                    task(id = 2L, rank = "a1"),
                    task(id = 3L, rank = "a2"),
                )

            useCase(fromIndex = 0, toIndex = 2, tasks = tasks)

            val rankSlot = slot<String>()
            coVerify(exactly = 1) { taskRepository.updateTaskRank(1L, capture(rankSlot)) }
            coVerify(exactly = 0) { taskRepository.updateTasks(any()) }
            assertThat(rankSlot.captured).isGreaterThan("a2")
        }

    @Test
    fun `inserting between two neighbors mutates only the moved task`() =
        runTest {
            val tasks =
                listOf(
                    task(id = 1L, rank = "a0"),
                    task(id = 2L, rank = "a1"),
                    task(id = 3L, rank = "a2"),
                )

            useCase(fromIndex = 2, toIndex = 1, tasks = tasks)

            val rankSlot = slot<String>()
            coVerify(exactly = 1) { taskRepository.updateTaskRank(3L, capture(rankSlot)) }
            coVerify(exactly = 0) { taskRepository.updateTasks(any()) }
            assertThat(rankSlot.captured).isGreaterThan("a0")
            assertThat(rankSlot.captured).isLessThan("a1")
        }

    @Test
    fun `no-op when from and to are the same index`() =
        runTest {
            val tasks = listOf(task(id = 1L, rank = "a0"), task(id = 2L, rank = "a1"))

            useCase(fromIndex = 0, toIndex = 0, tasks = tasks)

            coVerify(exactly = 0) { taskRepository.updateTaskRank(any(), any()) }
            coVerify(exactly = 0) { taskRepository.updateTasks(any()) }
        }

    @Test
    fun `falls back to rebalancing when equal ranks collide`() =
        runTest {
            val tasks =
                listOf(
                    task(id = 1L, rank = "a5"),
                    task(id = 2L, rank = "a5"),
                    task(id = 3L, rank = "a5"),
                )

            useCase(fromIndex = 2, toIndex = 1, tasks = tasks)

            val slot = slot<List<Task>>()
            coVerify(exactly = 0) { taskRepository.updateTaskRank(any(), any()) }
            coVerify(exactly = 1) { taskRepository.updateTasks(capture(slot)) }
            val updatedById = slot.captured.associateBy { it.id }
            assertThat(updatedById[3L]?.rank).isGreaterThan("a5")
            assertThat(updatedById[2L]?.rank).isGreaterThan(updatedById[3L]!!.rank)
            assertThat(updatedById[2L]?.rank).isLessThan("a6")
        }

    @Test
    fun `falls back to redistributing slice ranks when length guard triggers`() =
        runTest {
            val prev = "a0"
            var next = "a1"
            while (next.length <= FractionalRank.MAX_RANK_LENGTH) {
                next = FractionalRank.between(prev, next)
            }
            val tasks =
                listOf(
                    task(id = 1L, rank = prev),
                    task(id = 2L, rank = next),
                    task(id = 3L, rank = "a5"),
                )

            useCase(fromIndex = 2, toIndex = 1, tasks = tasks)

            val slot = slot<List<Task>>()
            coVerify(exactly = 0) { taskRepository.updateTaskRank(any(), any()) }
            coVerify(exactly = 1) { taskRepository.updateTasks(capture(slot)) }
            val updatedById = slot.captured.associateBy { it.id }
            val newMiddleRank = requireNotNull(updatedById[3L]?.rank)
            assertThat(newMiddleRank).isGreaterThan("a0")
            assertThat(newMiddleRank).isLessThan("a5")
            assertThat(newMiddleRank.length).isAtMost(FractionalRank.MAX_RANK_LENGTH)
            assertThat(updatedById[2L]?.rank).isEqualTo("a5")
        }

    private fun task(
        id: Long,
        rank: String,
    ) = Task(
        id = id,
        title = "Task $id",
        description = "",
        rank = rank,
    )
}
