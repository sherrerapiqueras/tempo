package com.mandrecode.tempo.features.tasks.data.repository

import androidx.room.withTransaction
import com.mandrecode.tempo.core.data.RestoreConflictException
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.core.data.local.dao.TaskDao
import com.mandrecode.tempo.core.data.local.dao.chunkedFlatMap
import com.mandrecode.tempo.core.di.IoDispatcher
import com.mandrecode.tempo.core.domain.model.UNSET_TIMESTAMP
import com.mandrecode.tempo.features.tasks.data.mapper.toDomain
import com.mandrecode.tempo.features.tasks.data.mapper.toEntity
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.model.TaskDeletionSnapshot
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDateTime
import java.util.UUID
import javax.inject.Inject

class TaskRepositoryImpl
    @Inject
    constructor(
        private val taskDao: TaskDao,
        private val database: TempoDatabase,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : TaskRepository {
        override fun getAllTasks(): Flow<List<Task>> =
            combine(
                taskDao.getAllTasks().distinctUntilChanged(),
                database.taskAttachmentDao().observeTaskIdsWithAttachments().distinctUntilChanged(),
            ) { entities, idsWithAttachments ->
                val withAttachments = idsWithAttachments.toSet()
                entities.map { entity ->
                    val task = entity.toDomain()
                    if (entity.id in withAttachments) task.copy(hasAttachments = true) else task
                }
            }.distinctUntilChanged()
                .flowOn(ioDispatcher)

        override suspend fun getTaskById(id: Long): Task? = taskDao.getTaskById(id)?.toDomain()

        override suspend fun getTaskByUid(uid: String): Task? = taskDao.getTaskByUid(uid)?.toDomain()

        override fun getSubtasks(parentId: Long): Flow<List<Task>> =
            taskDao
                .getSubtasks(parentId)
                .distinctUntilChanged()
                .map { it.toDomain() }
                .distinctUntilChanged()
                .flowOn(ioDispatcher)

        override suspend fun getSubtasksSync(parentId: Long): List<Task> = taskDao.getSubtasksSync(parentId).toDomain()

        override suspend fun getTasksWithReminders(): List<Task> = taskDao.getTasksWithReminders().toDomain()

        override suspend fun getMaxRank(categoryId: Long): String? = taskDao.getMaxRank(categoryId)

        override suspend fun getMaxSubtaskRank(parentId: Long): String? = taskDao.getMaxSubtaskRank(parentId)

        override suspend fun clearAllReminders() = taskDao.clearAllReminders()

        override suspend fun insertTask(task: Task): Long = taskDao.insertTask(task.toEntity())

        override suspend fun insertTasks(tasks: List<Task>): List<Long> = taskDao.insertTasks(tasks.toEntity())

        override suspend fun updateTask(task: Task) =
            database.withTransaction {
                val oldTask = taskDao.getTaskById(task.id)
                val entity = task.toEntity().withValidSection(oldTask)
                if (oldTask != null && oldTask.categoryId != entity.categoryId) {
                    taskDao.updateSubtasksCategory(entity.id, entity.categoryId)
                }
                taskDao.updateTask(entity)
            }

        override suspend fun updateTasks(tasks: List<Task>) =
            database.withTransaction {
                val stored = taskDao.getTasksByIds(tasks.map { it.id }).associateBy { it.id }
                taskDao.updateTasks(
                    tasks.map { task -> task.toEntity().withValidSection(stored[task.id]) },
                )
            }

        override suspend fun deleteTask(task: Task) {
            taskDao.deleteTaskTrees(listOf(task.id))
        }

        override suspend fun deleteTaskWithSnapshot(taskId: Long): TaskDeletionSnapshot.TaskTree =
            database.withTransaction {
                val tasks = taskDao.getTaskTrees(listOf(taskId))
                require(tasks.any { it.id == taskId })
                taskDao.deleteTaskTrees(listOf(taskId))
                TaskDeletionSnapshot.TaskTree(
                    rootTaskId = taskId,
                    tasks = tasks.toDomain(),
                )
            }

        override suspend fun deleteCompletedTasksWithSnapshot(categoryId: Long): TaskDeletionSnapshot.CompletedTasks =
            database.withTransaction {
                val completedParentIds = taskDao.getCompletedTopLevelTaskIds(categoryId)
                val tasks =
                    if (completedParentIds.isEmpty()) {
                        emptyList()
                    } else {
                        taskDao.getTaskTrees(completedParentIds)
                    }
                if (tasks.isNotEmpty()) {
                    taskDao.deleteTaskTrees(completedParentIds)
                }
                TaskDeletionSnapshot.CompletedTasks(
                    categoryId = categoryId,
                    tasks = tasks.toDomain(),
                )
            }

        override suspend fun restoreDeletedTasks(snapshot: TaskDeletionSnapshot) {
            if (snapshot.tasks.isEmpty()) return
            database.withTransaction {
                val tombstoneDao = database.tombstoneDao()
                val sortedEntities = snapshot.tasks.sortedParentFirst().map { it.toEntity() }
                val existingById =
                    sortedEntities
                        .map { it.id }
                        .chunkedFlatMap { ids -> taskDao.getTasksByIds(ids) }
                        .associateBy { it.id }
                val toInsert = mutableListOf<TaskEntity>()
                sortedEntities.forEach { entity ->
                    val existing = existingById[entity.id]
                    val synced =
                        existing == null &&
                            entity.uid.isNotEmpty() &&
                            tombstoneDao.isSynced(entity.uid, TABLE_TASKS)
                    val candidate =
                        if (synced) {
                            entity.copy(
                                uid = UUID.randomUUID().toString(),
                                createdAt = UNSET_TIMESTAMP,
                                updatedAt = UNSET_TIMESTAMP,
                                spawnEpoch = 0,
                            )
                        } else {
                            entity
                        }
                    when {
                        existing == null -> toInsert += candidate
                        existing != entity -> throw RestoreConflictException("task ${entity.id}")
                    }
                }
                if (toInsert.isNotEmpty()) {
                    taskDao.insertTasks(toInsert)
                }
            }
        }

        override suspend fun toggleTaskCompletion(
            id: Long,
            isCompleted: Boolean,
            completedAt: LocalDateTime?,
        ) = taskDao.updateTaskCompletion(id, isCompleted, completedAt?.toString())

        override suspend fun updateSubtasksCompletion(
            parentId: Long,
            isCompleted: Boolean,
            completedAt: LocalDateTime?,
        ) = taskDao.updateSubtasksCompletion(parentId, isCompleted, completedAt?.toString())

        override suspend fun completeIncompleteSubtasks(
            parentId: Long,
            completedAt: LocalDateTime,
        ) = taskDao.completeIncompleteSubtasks(parentId, completedAt.toString())

        override suspend fun updateTaskReminderDate(
            taskId: Long,
            reminderDate: LocalDateTime?,
        ) = taskDao.updateTaskReminderDate(taskId, reminderDate?.toString())

        override suspend fun updateTaskRank(
            taskId: Long,
            rank: String,
        ) = taskDao.updateTaskRank(taskId, rank)

        override suspend fun deleteTasksByCategoryId(id: Long) = taskDao.deleteTasksByCategoryId(id)

        override suspend fun deleteCompletedTasksByCategoryId(categoryId: Long) {
            val completedParentIds = taskDao.getCompletedTopLevelTaskIds(categoryId)
            if (completedParentIds.isNotEmpty()) {
                taskDao.deleteTaskTrees(completedParentIds)
            }
        }

        override suspend fun deleteCompletedTasksAtOrBefore(cutoff: LocalDateTime) =
            taskDao.deleteCompletedTaskTreesAtOrBefore(cutoff.toString())

        override suspend fun updateTaskNextInstanceId(
            taskId: Long,
            nextInstanceId: Long?,
        ) = taskDao.updateTaskNextInstanceId(taskId, nextInstanceId)

        override suspend fun deleteTaskWithSubtasks(taskId: Long) =
            database.withTransaction {
                taskDao.deleteTaskTrees(listOf(taskId))
            }

        override suspend fun <R> runInTransaction(block: suspend () -> R): R = database.withTransaction { block() }

        private companion object {
            const val TABLE_TASKS = "tasks"
        }
    }

/**
 * A section belongs to one category (#61), so it cannot follow a task out of it, and only top-level
 * tasks are sectioned, so a task that is (or becomes) a subtask has none. Enforced here, at the
 * single write point, rather than by every caller that can move a task.
 */
private fun TaskEntity.withValidSection(stored: TaskEntity?): TaskEntity {
    val leavesCategory = stored != null && stored.categoryId != categoryId
    return if (sectionId != null && (leavesCategory || parentTaskId != null)) copy(sectionId = null) else this
}
