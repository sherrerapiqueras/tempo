package com.mandrecode.tempo.features.tasks.data.repository

import androidx.room.withTransaction
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.core.data.local.dao.TaskDao
import com.mandrecode.tempo.core.domain.model.UNSET_TIMESTAMP
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.model.TaskDeletionSnapshot
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TaskRepositoryTest {
    private lateinit var repository: TaskRepository
    private lateinit var taskDao: TaskDao
    private lateinit var database: TempoDatabase

    @Before
    fun setup() {
        taskDao = mockk(relaxed = true)
        database = mockk(relaxed = true)
        mockkStatic("androidx.room.RoomDatabaseKt")
        @Suppress("UNCHECKED_CAST")
        coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
            (args[1] as (suspend () -> Any?)).invoke()
        }
        repository = TaskRepositoryImpl(taskDao, database, Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        unmockkStatic("androidx.room.RoomDatabaseKt")
    }

    /** The card's paperclip (#380) comes from the attachments table, matched up as tasks load. */
    @Test
    fun `loaded tasks know whether they have attachments`() =
        runTest {
            every { taskDao.getAllTasks() } returns
                flowOf(
                    listOf(
                        TaskEntity(categoryId = 0, id = 1L, title = "Lease", description = ""),
                        TaskEntity(categoryId = 0, id = 2L, title = "Groceries", description = ""),
                    ),
                )
            every { database.taskAttachmentDao().observeTaskIdsWithAttachments() } returns flowOf(listOf(1L))

            val tasks = repository.getAllTasks().first()

            assertThat(tasks.associate { it.id to it.hasAttachments }).containsExactly(1L, true, 2L, false)
        }

    @Test
    fun `deleteTaskWithSnapshot captures the full task tree before deleting`() =
        runTest {
            val root = TaskEntity(categoryId = 0, id = 10L, title = "Root", description = "")
            val child = TaskEntity(categoryId = 0, id = 11L, title = "Child", description = "", parentTaskId = 10L)
            val grandchild =
                TaskEntity(id = 12L, title = "Grandchild", description = "", categoryId = 0, parentTaskId = 11L)
            coEvery { taskDao.getTaskTrees(listOf(10L)) } returns listOf(root, child, grandchild)

            val result = repository.deleteTaskWithSnapshot(10L)

            assertThat(result.rootTaskId).isEqualTo(10L)
            assertThat(result.tasks.map(Task::id)).containsExactly(10L, 11L, 12L).inOrder()
            coVerify { taskDao.deleteTaskTrees(listOf(10L)) }
        }

    @Test
    fun `deleteCompletedTasksWithSnapshot captures completed trees`() =
        runTest {
            val root = TaskEntity(id = 20L, title = "Done", description = "", isCompleted = true, categoryId = 2L)
            val child = TaskEntity(id = 21L, title = "Child", description = "", categoryId = 2L, parentTaskId = 20L)
            val grandchild =
                TaskEntity(
                    id = 22L,
                    title = "Grandchild",
                    description = "",
                    categoryId = 2L,
                    parentTaskId = 21L,
                )
            coEvery { taskDao.getCompletedTopLevelTaskIds(2L) } returns listOf(20L)
            coEvery { taskDao.getTaskTrees(listOf(20L)) } returns listOf(root, child, grandchild)

            val result = repository.deleteCompletedTasksWithSnapshot(2L)

            assertThat(result.tasks.map(Task::id)).containsExactly(20L, 21L, 22L).inOrder()
            coVerify { taskDao.deleteTaskTrees(listOf(20L)) }
        }

    @Test
    fun `restoreDeletedTasks inserts missing tasks and accepts matching tasks parent first`() =
        runTest {
            val root = Task(id = 30L, title = "Root", description = "")
            val child = Task(id = 31L, title = "Child", description = "", parentTaskId = 30L)
            val grandchild = Task(id = 32L, title = "Grandchild", description = "", parentTaskId = 31L)
            coEvery { taskDao.getTasksByIds(listOf(30L, 31L, 32L)) } returns
                listOf(
                    TaskEntity(id = 31L, title = "Child", description = "", categoryId = 0L, parentTaskId = 30L),
                )

            repository.restoreDeletedTasks(
                TaskDeletionSnapshot.TaskTree(rootTaskId = 30L, tasks = listOf(grandchild, child, root)),
            )

            coVerify(exactly = 1) { taskDao.getTasksByIds(listOf(30L, 31L, 32L)) }
            coVerify {
                taskDao.insertTasks(
                    listOf(
                        TaskEntity(id = 30L, title = "Root", description = "", categoryId = 0L),
                        TaskEntity(
                            id = 32L,
                            title = "Grandchild",
                            description = "",
                            categoryId = 0L,
                            parentTaskId = 31L,
                        ),
                    ),
                )
            }
            coVerify(exactly = 0) { taskDao.updateTask(any()) }
        }

    @Test
    fun `restoreDeletedTasks rejects a reused task id`() =
        runTest {
            val snapshot =
                TaskDeletionSnapshot.TaskTree(
                    rootTaskId = 30L,
                    tasks = listOf(Task(id = 30L, title = "Deleted", description = "")),
                )
            coEvery { taskDao.getTasksByIds(listOf(30L)) } returns
                listOf(TaskEntity(id = 30L, title = "Unrelated", description = "", categoryId = 0))

            val result = runCatching { repository.restoreDeletedTasks(snapshot) }

            assertThat(result.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
            coVerify(exactly = 0) { taskDao.updateTask(any()) }
        }

    @Test
    fun `restoreDeletedTasks returns early for empty snapshot`() =
        runTest {
            repository.restoreDeletedTasks(
                TaskDeletionSnapshot.TaskTree(rootTaskId = 1L, tasks = emptyList()),
            )

            coVerify(exactly = 0) { taskDao.getTasksByIds(any()) }
            coVerify(exactly = 0) { taskDao.insertTasks(any()) }
        }

    @Test
    fun `restoreDeletedTasks chunks IN lookup when snapshot exceeds SQLite bind limit`() =
        runTest {
            val tasks = (1L..950L).map { id -> Task(id = id, title = "Task $id", description = "") }
            val capturedChunks = mutableListOf<List<Long>>()
            coEvery { taskDao.getTasksByIds(capture(capturedChunks)) } returns emptyList()

            repository.restoreDeletedTasks(
                TaskDeletionSnapshot.TaskTree(rootTaskId = 1L, tasks = tasks),
            )

            assertThat(capturedChunks.map { it.size }).containsExactly(900, 50).inOrder()
            coVerify(exactly = 1) { taskDao.insertTasks(match { it.size == 950 }) }
        }

    @Test
    fun `deleteCompletedTasksByCategoryId deletes top level tasks and subtasks`() =
        runTest {
            val categoryId = 1L
            val parentIds = listOf(10L, 11L)
            coEvery { taskDao.getCompletedTopLevelTaskIds(categoryId) } returns parentIds

            repository.deleteCompletedTasksByCategoryId(categoryId)

            coVerify { taskDao.getCompletedTopLevelTaskIds(categoryId) }
            coVerify { taskDao.deleteTaskTrees(parentIds) }
        }

    @Test
    fun `deleteCompletedTasksByCategoryId does nothing when no completed top level tasks`() =
        runTest {
            val categoryId = 1L
            coEvery { taskDao.getCompletedTopLevelTaskIds(categoryId) } returns emptyList()

            repository.deleteCompletedTasksByCategoryId(categoryId)

            coVerify { taskDao.getCompletedTopLevelTaskIds(categoryId) }
            coVerify(exactly = 0) { taskDao.deleteTaskTrees(any()) }
        }

    @Test
    fun `deleteCompletedTasksAtOrBefore deletes eligible task trees`() =
        runTest {
            val cutoff = LocalDateTime(2026, 6, 13, 10, 30)
            repository.deleteCompletedTasksAtOrBefore(cutoff)

            coVerify { taskDao.deleteCompletedTaskTreesAtOrBefore(cutoff.toString()) }
        }

    @Test
    fun `updateTask clears the section when the category changes`() =
        runTest {
            coEvery { taskDao.getTaskById(5L) } returns
                TaskEntity(id = 5L, title = "Buy litter", description = "", categoryId = 1L, sectionId = 9L)

            repository.updateTask(
                Task(id = 5L, title = "Buy litter", description = "", categoryId = 2L, sectionId = 9L),
            )

            coVerify { taskDao.updateTask(match { it.categoryId == 2L && it.sectionId == null }) }
        }

    @Test
    fun `updateTask keeps the section within the same category`() =
        runTest {
            coEvery { taskDao.getTaskById(5L) } returns
                TaskEntity(id = 5L, title = "Buy litter", description = "", categoryId = 1L, sectionId = null)

            repository.updateTask(
                Task(id = 5L, title = "Buy litter", description = "", categoryId = 1L, sectionId = 9L),
            )

            coVerify { taskDao.updateTask(match { it.sectionId == 9L }) }
        }

    @Test
    fun `updateTasks clears the section of each task that changes category`() =
        runTest {
            coEvery { taskDao.getTasksByIds(listOf(5L, 6L)) } returns
                listOf(
                    TaskEntity(id = 5L, title = "A", description = "", categoryId = 1L, sectionId = 9L),
                    TaskEntity(id = 6L, title = "B", description = "", categoryId = 1L, sectionId = 9L),
                )

            repository.updateTasks(
                listOf(
                    Task(id = 5L, title = "A", description = "", categoryId = 2L, sectionId = 9L),
                    Task(id = 6L, title = "B", description = "", categoryId = 1L, sectionId = 9L),
                ),
            )

            coVerify {
                taskDao.updateTasks(
                    match { tasks ->
                        tasks.first { it.id == 5L }.sectionId == null && tasks.first { it.id == 6L }.sectionId == 9L
                    },
                )
            }
        }

    @Test
    fun `updateTask drops the section of a task that is a subtask`() =
        runTest {
            coEvery { taskDao.getTaskById(5L) } returns
                TaskEntity(id = 5L, title = "Buy litter", description = "", categoryId = 1L, sectionId = 9L)

            repository.updateTask(
                Task(
                    id = 5L,
                    title = "Buy litter",
                    description = "",
                    categoryId = 1L,
                    parentTaskId = 2L,
                    sectionId = 9L,
                ),
            )

            coVerify { taskDao.updateTask(match { it.sectionId == null }) }
        }

    @Test
    fun `updateTask cascades category change to direct subtasks inside a transaction`() =
        runTest {
            coEvery { taskDao.getTaskById(5L) } returns
                TaskEntity(id = 5L, title = "Parent", description = "", categoryId = 1L)

            repository.updateTask(
                Task(id = 5L, title = "Parent", description = "", categoryId = 2L),
            )

            coVerifyOrder {
                database.withTransaction(any<suspend () -> Any?>())
                taskDao.getTaskById(5L)
                taskDao.updateSubtasksCategory(5L, 2L)
                taskDao.updateTask(match { it.id == 5L && it.categoryId == 2L })
            }
            coVerify(exactly = 0) { taskDao.updateTaskReminderDate(any(), any()) }
        }

    @Test
    fun `updateTask does not cascade category when unchanged`() =
        runTest {
            coEvery { taskDao.getTaskById(5L) } returns
                TaskEntity(id = 5L, title = "Parent", description = "", categoryId = 1L)

            repository.updateTask(
                Task(id = 5L, title = "Parent updated", description = "", categoryId = 1L),
            )

            coVerify(exactly = 0) { taskDao.updateSubtasksCategory(any(), any()) }
            coVerify { taskDao.updateTask(match { it.id == 5L && it.title == "Parent updated" }) }
        }

    @Test
    fun `restoreDeletedTasks keeps uid when tombstone is unsynced`() =
        runTest {
            val rootUid = "11111111-1111-4111-8111-111111111111"
            val root = Task(id = 30L, title = "Root", description = "", uid = rootUid)
            coEvery { taskDao.getTasksByIds(listOf(30L)) } returns emptyList()
            coEvery { database.tombstoneDao().isSynced(rootUid, "tasks") } returns false

            repository.restoreDeletedTasks(
                TaskDeletionSnapshot.TaskTree(rootTaskId = 30L, tasks = listOf(root)),
            )

            coVerify { taskDao.insertTasks(match { it.single().id == 30L && it.single().uid == rootUid }) }
        }

    @Test
    fun `restoreDeletedTasks mints fresh uuid4 uids when tombstone is synced while keeping ids and parent links`() =
        runTest {
            val rootUid = "11111111-1111-4111-8111-111111111111"
            val childUid = "22222222-2222-4222-8222-222222222222"
            val root =
                Task(
                    id = 30L,
                    title = "Root",
                    description = "",
                    uid = rootUid,
                    spawnEpoch = 3,
                    createdAt = 1_000L,
                    updatedAt = 2_000L,
                )
            val child =
                Task(
                    id = 31L,
                    title = "Child",
                    description = "",
                    parentTaskId = 30L,
                    uid = childUid,
                    spawnEpoch = 1,
                    createdAt = 1_100L,
                    updatedAt = 2_100L,
                )
            coEvery { taskDao.getTasksByIds(listOf(30L, 31L)) } returns emptyList()
            coEvery { database.tombstoneDao().isSynced(rootUid, "tasks") } returns true
            coEvery { database.tombstoneDao().isSynced(childUid, "tasks") } returns true

            val uuidV4 = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
            repository.restoreDeletedTasks(
                TaskDeletionSnapshot.TaskTree(rootTaskId = 30L, tasks = listOf(child, root)),
            )

            coVerify {
                taskDao.insertTasks(
                    match { inserted ->
                        val insertedRoot = inserted.first { it.id == 30L }
                        val insertedChild = inserted.first { it.id == 31L }
                        insertedRoot.uid != rootUid &&
                            uuidV4.matches(insertedRoot.uid) &&
                            insertedRoot.createdAt == UNSET_TIMESTAMP &&
                            insertedRoot.updatedAt == UNSET_TIMESTAMP &&
                            insertedRoot.spawnEpoch == 0 &&
                            insertedChild.uid != childUid &&
                            uuidV4.matches(insertedChild.uid) &&
                            insertedChild.createdAt == UNSET_TIMESTAMP &&
                            insertedChild.updatedAt == UNSET_TIMESTAMP &&
                            insertedChild.spawnEpoch == 0 &&
                            insertedChild.parentTaskId == 30L
                    },
                )
            }
        }
}
