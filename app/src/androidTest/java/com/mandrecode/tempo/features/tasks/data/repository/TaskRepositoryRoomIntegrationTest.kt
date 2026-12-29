package com.mandrecode.tempo.features.tasks.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.local.InMemoryTempoDatabaseRule
import com.mandrecode.tempo.features.tasks.domain.model.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TaskRepositoryRoomIntegrationTest {
    @get:Rule
    val databaseRule = InMemoryTempoDatabaseRule()

    private lateinit var repository: TaskRepositoryImpl

    @Before
    fun setUp() {
        repository = TaskRepositoryImpl(databaseRule.database.taskDao(), databaseRule.database, Dispatchers.IO)
    }

    @Test
    fun insertAndFetchTask_roundTripsThroughRoom() =
        runTest {
            val reminder = LocalDateTime(2026, 6, 20, 9, 30)
            val insertedId =
                repository.insertTask(
                    Task(
                        title = "Prepare report",
                        description = "Weekly metrics",
                        categoryId = 7L,
                        reminderDate = reminder,
                        rank = "a4",
                    ),
                )

            val fetched = repository.getTaskById(insertedId)

            assertThat(fetched).isNotNull()
            assertThat(fetched!!.title).isEqualTo("Prepare report")
            assertThat(fetched.categoryId).isEqualTo(7L)
            assertThat(fetched.reminderDate).isEqualTo(reminder)
            assertThat(fetched.rank).isEqualTo("a4")
        }

    @Test
    fun updateTaskCategory_propagatesToSubtasks() =
        runTest {
            val parentId =
                repository.insertTask(
                    Task(
                        title = "Parent",
                        description = "",
                        categoryId = 1L,
                    ),
                )
            val subtaskId =
                repository.insertTask(
                    Task(
                        title = "Subtask",
                        description = "",
                        categoryId = 1L,
                        parentTaskId = parentId,
                    ),
                )

            repository.updateTask(
                Task(
                    id = parentId,
                    title = "Parent",
                    description = "",
                    categoryId = 2L,
                ),
            )

            val subtask = repository.getTaskById(subtaskId)
            val subtasksFlow = repository.getSubtasks(parentId).first()

            assertThat(subtask).isNotNull()
            assertThat(subtask!!.categoryId).isEqualTo(2L)
            assertThat(subtasksFlow.single().categoryId).isEqualTo(2L)
        }

    @Test
    fun deleteTaskWithSnapshot_restorePreservesIdsAndHierarchy() =
        runTest {
            val parentId = repository.insertTask(Task(title = "Parent", description = "", categoryId = 1))
            val childId =
                repository.insertTask(
                    Task(title = "Child", description = "", categoryId = 1, parentTaskId = parentId, rank = "a3"),
                )
            val grandchildId =
                repository.insertTask(
                    Task(
                        title = "Grandchild",
                        description = "",
                        categoryId = 1,
                        parentTaskId = childId,
                        rank = "a2",
                    ),
                )

            val identityBefore = repository.getTaskById(childId)!!.let { Triple(it.uid, it.createdAt, it.updatedAt) }
            assertThat(identityBefore.first).isNotEmpty()

            val snapshot = repository.deleteTaskWithSnapshot(parentId)
            assertThat(repository.getTaskById(parentId)).isNull()
            assertThat(repository.getTaskById(childId)).isNull()
            assertThat(repository.getTaskById(grandchildId)).isNull()

            repository.restoreDeletedTasks(snapshot)
            repository.restoreDeletedTasks(snapshot)

            assertThat(repository.getTaskById(parentId)).isNotNull()
            assertThat(repository.getTaskById(childId)!!.parentTaskId).isEqualTo(parentId)
            assertThat(repository.getTaskById(childId)!!.rank).isEqualTo("a3")
            assertThat(repository.getTaskById(grandchildId)!!.parentTaskId).isEqualTo(childId)
            assertThat(repository.getTaskById(grandchildId)!!.rank).isEqualTo("a2")
            // Undo brings back the same record, not a new one with the same content (#30).
            assertThat(repository.getTaskById(childId)!!.let { Triple(it.uid, it.createdAt, it.updatedAt) })
                .isEqualTo(identityBefore)
        }

    @Test
    fun deleteCompletedTasksWithSnapshot_capturesAndDeletesAllDescendants() =
        runTest {
            val parentId =
                repository.insertTask(
                    Task(title = "Done", description = "", categoryId = 3L, isCompleted = true),
                )
            val childId =
                repository.insertTask(
                    Task(title = "Child", description = "", categoryId = 3L, parentTaskId = parentId),
                )
            val grandchildId =
                repository.insertTask(
                    Task(title = "Grandchild", description = "", categoryId = 3L, parentTaskId = childId),
                )

            val snapshot = repository.deleteCompletedTasksWithSnapshot(3L)

            assertThat(snapshot.tasks.map(Task::id)).containsExactly(parentId, childId, grandchildId).inOrder()
            assertThat(repository.getTaskById(parentId)).isNull()
            assertThat(repository.getTaskById(childId)).isNull()
            assertThat(repository.getTaskById(grandchildId)).isNull()
        }

    @Test
    fun restoreDeletedTasks_reusedChildIdRollsBackParentInsert() =
        runTest {
            val parentId = repository.insertTask(Task(title = "Parent", description = ""))
            val childId = repository.insertTask(Task(title = "Child", description = "", parentTaskId = parentId))
            val snapshot = repository.deleteTaskWithSnapshot(parentId)
            repository.insertTask(Task(id = childId, title = "Unrelated", description = ""))

            val result = runCatching { repository.restoreDeletedTasks(snapshot) }

            assertThat(result.isFailure).isTrue()
            assertThat(repository.getTaskById(parentId)).isNull()
            assertThat(repository.getTaskById(childId)?.title).isEqualTo("Unrelated")
        }

    @Test
    fun deleteCompletedTasksByCategoryId_deletesParentsAndSubtasks() =
        runTest {
            val completedParentId =
                repository.insertTask(
                    Task(
                        title = "Done parent",
                        description = "",
                        categoryId = 3L,
                        isCompleted = true,
                        completedAt = LocalDateTime(2026, 6, 17, 12, 0),
                    ),
                )
            repository.insertTask(
                Task(
                    title = "Done child",
                    description = "",
                    categoryId = 3L,
                    parentTaskId = completedParentId,
                    isCompleted = true,
                    completedAt = LocalDateTime(2026, 6, 17, 12, 0),
                ),
            )

            repository.deleteCompletedTasksByCategoryId(3L)

            assertThat(repository.getTaskById(completedParentId)).isNull()
            assertThat(repository.getSubtasksSync(completedParentId)).isEmpty()
        }

    @Test
    fun deleteCompletedTasksAtOrBefore_removesOnlyEligibleTaskTrees() =
        runTest {
            val oldParentId =
                repository.insertTask(
                    Task(
                        title = "Old completed parent",
                        description = "",
                        isCompleted = true,
                        completedAt = LocalDateTime(2026, 6, 1, 12, 0),
                    ),
                )
            val oldChildId =
                repository.insertTask(
                    Task(
                        title = "Old child",
                        description = "",
                        parentTaskId = oldParentId,
                        isCompleted = true,
                        completedAt = LocalDateTime(2026, 6, 1, 12, 0),
                    ),
                )
            val nextOccurrenceId =
                repository.insertTask(
                    Task(
                        title = "Next periodic occurrence",
                        description = "",
                    ),
                )
            repository.updateTaskNextInstanceId(oldParentId, nextOccurrenceId)
            val recentId =
                repository.insertTask(
                    Task(
                        title = "Recent completed",
                        description = "",
                        isCompleted = true,
                        completedAt = LocalDateTime(2026, 7, 1, 12, 1),
                    ),
                )
            val incompleteId =
                repository.insertTask(
                    Task(
                        title = "Incomplete",
                        description = "",
                        isCompleted = false,
                    ),
                )
            val missingTimestampId =
                repository.insertTask(
                    Task(
                        title = "Missing timestamp",
                        description = "",
                        isCompleted = true,
                    ),
                )

            repository.deleteCompletedTasksAtOrBefore(LocalDateTime(2026, 7, 1, 12, 0))

            assertThat(repository.getTaskById(oldParentId)).isNull()
            assertThat(repository.getTaskById(oldChildId)).isNull()
            assertThat(repository.getTaskById(nextOccurrenceId)).isNotNull()
            assertThat(repository.getTaskById(recentId)).isNotNull()
            assertThat(repository.getTaskById(incompleteId)).isNotNull()
            assertThat(repository.getTaskById(missingTimestampId)).isNotNull()
        }

    @Test
    fun restoreDeletedTasks_afterTombstoneSynced_mintsFreshUidsAndKeepsSyncedTombstone() =
        runTest {
            val parentId =
                repository.insertTask(
                    Task(
                        title = "Parent",
                        description = "",
                        categoryId = 1L,
                        spawnEpoch = 3,
                        createdAt = 1_000L,
                        updatedAt = 2_000L,
                    ),
                )
            val childId =
                repository.insertTask(
                    Task(title = "Child", description = "", categoryId = 1L, parentTaskId = parentId),
                )
            val oldParentUid = repository.getTaskById(parentId)!!.uid
            val oldChildUid = repository.getTaskById(childId)!!.uid

            val snapshot = repository.deleteTaskWithSnapshot(parentId)
            val tombstoneDao = databaseRule.database.tombstoneDao()
            val syncedAt = 1_700_000_000_000L
            tombstoneDao.markSynced(oldParentUid, "tasks", syncedAt)
            tombstoneDao.markSynced(oldChildUid, "tasks", syncedAt)

            repository.restoreDeletedTasks(snapshot)

            val restoredParent = requireNotNull(repository.getTaskById(parentId))
            val restoredChild = requireNotNull(repository.getTaskById(childId))
            assertThat(restoredParent.uid).isNotEqualTo(oldParentUid)
            assertThat(restoredParent.spawnEpoch).isEqualTo(0)
            assertThat(restoredParent.createdAt).isGreaterThan(1_000L)
            assertThat(restoredParent.updatedAt).isGreaterThan(2_000L)
            assertThat(restoredChild.uid).isNotEqualTo(oldChildUid)
            assertThat(restoredChild.parentTaskId).isEqualTo(parentId)
            assertThat(tombstoneDao.isSynced(oldParentUid, "tasks")).isTrue()
            assertThat(tombstoneDao.isSynced(oldChildUid, "tasks")).isTrue()
            val journalPairs =
                databaseRule.database
                    .pendingChangeDao()
                    .getAll()
                    .map { it.uid to it.operation }
            assertThat(journalPairs).containsAtLeast(
                restoredParent.uid to com.mandrecode.tempo.core.data.entity.PendingChangeEntity.OPERATION_UPSERT,
                restoredChild.uid to com.mandrecode.tempo.core.data.entity.PendingChangeEntity.OPERATION_UPSERT,
            )
        }

    @Test
    fun tasksWithEqualRank_breakTiesByUidAscending() =
        runTest {
            val uidZ = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
            val uidA = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
            repository.insertTask(
                Task(title = "Second", description = "", categoryId = 5L, rank = "a0", uid = uidZ),
            )
            repository.insertTask(
                Task(title = "First", description = "", categoryId = 5L, rank = "a0", uid = uidA),
            )

            val ordered = databaseRule.database.taskDao().getTasksByCategoryId(5L)

            assertThat(ordered.map { it.uid }).containsExactly(uidA, uidZ).inOrder()
        }
}
