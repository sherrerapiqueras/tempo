package com.mandrecode.tempo.features.tasks.domain.usecase

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.core.domain.model.UNSET_UID
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.repository.CategoryRepository
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import org.junit.Test

class GetUndatedTasksUseCaseTest {
    private val taskRepository: TaskRepository = mockk(relaxed = true)
    private val categoryRepository: CategoryRepository = mockk(relaxed = true)
    private val useCase = GetUndatedTasksUseCase(taskRepository, categoryRepository)

    private val work = Category(id = 1L, name = "Work", icon = "work")
    private val home = Category(id = 2L, name = "Home", icon = null)

    @Test
    fun `lists open top-level tasks without a reminder`() =
        runTest {
            givenTasks(
                task(id = 1L, title = "Call the plumber"),
                task(id = 2L, title = "Renew the passport"),
            )

            useCase().test {
                assertThat(awaitItem().map { it.task.title })
                    .containsExactly("Call the plumber", "Renew the passport")
                awaitComplete()
            }
        }

    @Test
    fun `excludes subtasks, completed work and tasks that already have a date`() =
        runTest {
            givenTasks(
                task(id = 1L, title = "Loose end"),
                task(id = 2L, title = "Step", parentTaskId = 1L),
                task(id = 3L, title = "Done", isCompleted = true),
                task(id = 4L, title = "Dated", reminderDate = LocalDateTime(2026, 8, 4, 9, 0)),
            )

            useCase().test {
                assertThat(awaitItem().map { it.task.title }).containsExactly("Loose end")
                awaitComplete()
            }
        }

    @Test
    fun `carries a task's own steps, in their order`() =
        runTest {
            givenTasks(
                task(id = 1L, title = "Move flat"),
                task(id = 3L, title = "Second step", parentTaskId = 1L, rank = "a2"),
                task(id = 2L, title = "First step", parentTaskId = 1L, rank = "a1"),
                task(id = 4L, title = "Unrelated"),
            )

            useCase().test {
                val rows = awaitItem().associateBy { it.task.title }
                assertThat(rows.getValue("Move flat").subtasks.map { it.title })
                    .containsExactly("First step", "Second step")
                    .inOrder()
                assertThat(rows.getValue("Unrelated").subtasks).isEmpty()
                awaitComplete()
            }
        }

    @Test
    fun `carries each task's category`() =
        runTest {
            givenTasks(
                task(id = 1L, title = "Invoice", categoryId = work.id),
                task(id = 2L, title = "Bins", categoryId = home.id),
            )

            useCase().test {
                val byTitle = awaitItem().associateBy { it.task.title }
                assertThat(byTitle.getValue("Invoice").category).isEqualTo(work)
                assertThat(byTitle.getValue("Bins").category).isEqualTo(home)
                awaitComplete()
            }
        }

    @Test
    fun `a task whose category is missing still appears`() =
        runTest {
            givenTasks(task(id = 1L, title = "Orphan", categoryId = 99L))

            useCase().test {
                val only = awaitItem().single()
                assertThat(only.task.title).isEqualTo("Orphan")
                assertThat(only.category).isNull()
                awaitComplete()
            }
        }

    @Test
    fun `unprioritized rows are ordered by rank order`() =
        runTest {
            givenTasks(
                task(id = 1L, title = "Third", rank = "a3"),
                task(id = 2L, title = "First", rank = "a1"),
                task(id = 3L, title = "Second", rank = "a2"),
            )

            useCase().test {
                assertThat(awaitItem().map { it.task.title })
                    .containsExactly("First", "Second", "Third")
                    .inOrder()
                awaitComplete()
            }
        }

    @Test
    fun `pinnedTo keeps a task that has since been given a date`() =
        runTest {
            givenTasks(
                task(id = 1L, title = "Just planned", reminderDate = LocalDateTime(2026, 8, 4, 9, 0)),
                task(id = 2L, title = "Still loose"),
                task(id = 3L, title = "Never in the sheet"),
            )

            useCase.pinnedTo(setOf(1L, 2L)).test {
                assertThat(awaitItem().map { it.task.title })
                    .containsExactly("Just planned", "Still loose")
                awaitComplete()
            }
        }

    @Test
    fun `pinnedTo drops a task that no longer exists`() =
        runTest {
            givenTasks(task(id = 2L, title = "Survivor"))

            useCase.pinnedTo(setOf(1L, 2L)).test {
                assertThat(awaitItem().map { it.task.title }).containsExactly("Survivor")
                awaitComplete()
            }
        }

    @Test
    fun `rows are ordered by priority with unset last`() =
        runTest {
            givenTasks(
                task(id = 1L, title = "Low", priority = Priority.LOW, rank = "a1"),
                task(id = 2L, title = "Unset", priority = null, rank = "a0"),
                task(id = 3L, title = "High", priority = Priority.HIGH, rank = "a9"),
                task(id = 4L, title = "Medium", priority = Priority.MEDIUM, rank = "a5"),
            )

            useCase().test {
                assertThat(awaitItem().map { it.task.title })
                    .containsExactly("High", "Medium", "Low", "Unset")
                    .inOrder()
                awaitComplete()
            }
        }

    @Test
    fun `ties within the same priority and among unprioritized tasks break by rank then uid then id`() =
        runTest {
            givenTasks(
                task(id = 1L, title = "High late", priority = Priority.HIGH, rank = "a2"),
                task(id = 2L, title = "High early", priority = Priority.HIGH, rank = "a1"),
                task(id = 3L, title = "Medium u2", priority = Priority.MEDIUM, rank = "a0", uid = "u2"),
                task(id = 4L, title = "Medium u1", priority = Priority.MEDIUM, rank = "a0", uid = "u1"),
                task(id = 20L, title = "Low id20", priority = Priority.LOW, rank = "a0", uid = "u0"),
                task(id = 10L, title = "Low id10", priority = Priority.LOW, rank = "a0", uid = "u0"),
                task(id = 30L, title = "Unset u2", priority = null, rank = "a0", uid = "u2"),
                task(id = 40L, title = "Unset u1 id40", priority = null, rank = "a0", uid = "u1"),
                task(id = 35L, title = "Unset u1 id35", priority = null, rank = "a0", uid = "u1"),
            )

            useCase().test {
                assertThat(awaitItem().map { it.task.title })
                    .containsExactly(
                        "High early",
                        "High late",
                        "Medium u1",
                        "Medium u2",
                        "Low id10",
                        "Low id20",
                        "Unset u1 id35",
                        "Unset u1 id40",
                        "Unset u2",
                    ).inOrder()
                awaitComplete()
            }
        }

    @Test
    fun `subtasks retain manual rank order regardless of subtask priority`() =
        runTest {
            givenTasks(
                task(id = 1L, title = "Parent"),
                task(id = 2L, title = "High late", parentTaskId = 1L, rank = "a2", priority = Priority.HIGH),
                task(id = 3L, title = "Low mid", parentTaskId = 1L, rank = "a1", priority = Priority.LOW),
                task(id = 4L, title = "Unset first", parentTaskId = 1L, rank = "a0", priority = null),
            )

            useCase().test {
                val parent = awaitItem().single()
                assertThat(parent.subtasks.map { it.title })
                    .containsExactly("Unset first", "Low mid", "High late")
                    .inOrder()
                awaitComplete()
            }
        }

    @Test
    fun `pinnedTo maintains priority order and reorders on live priority updates`() =
        runTest {
            val tasksFlow =
                MutableStateFlow(
                    listOf(
                        task(
                            id = 1L,
                            title = "Planned low",
                            priority = Priority.LOW,
                            rank = "a0",
                            reminderDate = LocalDateTime(2026, 8, 4, 9, 0),
                        ),
                        task(id = 2L, title = "Unset promoted", priority = null, rank = "a0"),
                        task(id = 3L, title = "High later", priority = Priority.HIGH, rank = "a1"),
                        task(id = 4L, title = "Medium", priority = Priority.MEDIUM, rank = "a0"),
                    ),
                )
            every { taskRepository.getAllTasks() } returns tasksFlow
            every { categoryRepository.getAllCategories() } returns flowOf(listOf(work, home))

            useCase.pinnedTo(setOf(1L, 2L, 3L, 4L)).test {
                assertThat(awaitItem().map { it.task.id })
                    .containsExactly(3L, 4L, 1L, 2L)
                    .inOrder()

                tasksFlow.value =
                    tasksFlow.value.map { current ->
                        if (current.id == 2L) current.copy(priority = Priority.HIGH) else current
                    }

                assertThat(awaitItem().map { it.task.id })
                    .containsExactly(2L, 3L, 4L, 1L)
                    .inOrder()
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun givenTasks(vararg tasks: Task) {
        every { taskRepository.getAllTasks() } returns flowOf(tasks.toList())
        every { categoryRepository.getAllCategories() } returns flowOf(listOf(work, home))
    }

    private fun task(
        id: Long,
        title: String,
        categoryId: Long = work.id,
        isCompleted: Boolean = false,
        reminderDate: LocalDateTime? = null,
        parentTaskId: Long? = null,
        rank: String = "a0",
        priority: Priority? = null,
        uid: String = UNSET_UID,
    ) = Task(
        id = id,
        title = title,
        description = "",
        categoryId = categoryId,
        isCompleted = isCompleted,
        reminderDate = reminderDate,
        parentTaskId = parentTaskId,
        rank = rank,
        priority = priority,
        uid = uid,
    )
}
