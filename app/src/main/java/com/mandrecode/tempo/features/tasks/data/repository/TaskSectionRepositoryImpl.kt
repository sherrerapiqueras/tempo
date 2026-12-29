package com.mandrecode.tempo.features.tasks.data.repository

import androidx.room.withTransaction
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.core.data.local.dao.TaskDao
import com.mandrecode.tempo.core.data.local.dao.TaskSectionDao
import com.mandrecode.tempo.core.di.IoDispatcher
import com.mandrecode.tempo.core.domain.model.UNSET_TIMESTAMP
import com.mandrecode.tempo.core.domain.util.FractionalRank
import com.mandrecode.tempo.features.tasks.data.mapper.toDomain
import com.mandrecode.tempo.features.tasks.data.mapper.toEntity
import com.mandrecode.tempo.features.tasks.domain.model.SectionDeletionSnapshot
import com.mandrecode.tempo.features.tasks.domain.model.TaskSection
import com.mandrecode.tempo.features.tasks.domain.repository.TaskSectionRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject

class TaskSectionRepositoryImpl
    @Inject
    constructor(
        private val sectionDao: TaskSectionDao,
        private val taskDao: TaskDao,
        private val database: TempoDatabase,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : TaskSectionRepository {
        override fun getAllSections(): Flow<List<TaskSection>> =
            sectionDao
                .getAllSections()
                .distinctUntilChanged()
                .map { sections -> sections.map(TaskSectionEntity::toDomain) }
                .distinctUntilChanged()
                .flowOn(ioDispatcher)

        override suspend fun getSectionsByCategory(categoryId: Long): List<TaskSection> =
            sectionDao.getSectionsByCategorySync(categoryId).map(TaskSectionEntity::toDomain)

        override suspend fun getSectionById(id: Long): TaskSection? = sectionDao.getSectionById(id)?.toDomain()

        override suspend fun createSection(
            categoryId: Long,
            name: String,
            afterSectionId: Long?,
        ): Long =
            database.withTransaction {
                val existing = sectionDao.getSectionsByCategorySync(categoryId)
                val anchorIndex = afterSectionId?.let { target -> existing.indexOfFirst { it.id == target } } ?: -1
                if (anchorIndex >= 0) {
                    val prev = existing[anchorIndex].rank
                    val next = existing.getOrNull(anchorIndex + 1)?.rank
                    val candidate = FractionalRank.tryBetweenOrNull(prev, next)
                    if (candidate != null) {
                        return@withTransaction sectionDao.insertSection(
                            TaskSectionEntity(categoryId = categoryId, name = name, rank = candidate),
                        )
                    }
                    // Collision or length guard: insert then rebalance the category's sections.
                    val newId =
                        sectionDao.insertSection(
                            TaskSectionEntity(
                                categoryId = categoryId,
                                name = name,
                                rank = FractionalRank.after(existing.lastOrNull()?.rank),
                            ),
                        )
                    val ordered = existing.toMutableList()
                    val inserted = sectionDao.getSectionById(newId)
                    if (inserted != null) {
                        ordered.add(anchorIndex + 1, inserted)
                        val ranks = FractionalRank.generateNKeys(ordered.size)
                        ordered.zip(ranks).forEach { (section, rank) ->
                            if (section.rank != rank) sectionDao.updateRank(section.id, rank)
                        }
                    }
                    newId
                } else {
                    val nextRank = FractionalRank.after(existing.lastOrNull()?.rank)
                    sectionDao.insertSection(
                        TaskSectionEntity(categoryId = categoryId, name = name, rank = nextRank),
                    )
                }
            }

        override suspend fun renameSection(
            id: Long,
            name: String,
        ) = sectionDao.renameSection(id, name)

        override suspend fun updateRank(
            id: Long,
            rank: String,
        ) = sectionDao.updateRank(id, rank)

        override suspend fun updateRanks(ranks: Map<Long, String>) {
            database.withTransaction {
                ranks.forEach { (id, rank) -> sectionDao.updateRank(id, rank) }
            }
        }

        override suspend fun deleteSectionWithSnapshot(id: Long): SectionDeletionSnapshot? =
            database.withTransaction {
                val section = sectionDao.getSectionById(id) ?: return@withTransaction null
                val taskIds = taskDao.getTopLevelTaskIdsInSection(id)
                taskDao.clearSection(id)
                sectionDao.deleteSection(section)
                SectionDeletionSnapshot(section = section.toDomain(), taskIds = taskIds)
            }

        override suspend fun restoreDeletedSection(snapshot: SectionDeletionSnapshot) {
            database.withTransaction {
                if (sectionDao.getSectionById(snapshot.section.id) == null) {
                    val raw = snapshot.section.toEntity()
                    val isSynced =
                        raw.uid.isNotEmpty() &&
                            database.tombstoneDao().isSynced(raw.uid, TABLE_TASK_SECTIONS)
                    val entity =
                        if (isSynced) {
                            raw.copy(
                                uid = UUID.randomUUID().toString(),
                                createdAt = UNSET_TIMESTAMP,
                                updatedAt = UNSET_TIMESTAMP,
                            )
                        } else {
                            raw
                        }
                    sectionDao.insertSection(entity)
                }
                if (snapshot.taskIds.isNotEmpty()) {
                    // Tasks that left the category (or were deleted) in the meantime stay as they are.
                    taskDao.assignSection(snapshot.taskIds, snapshot.section.id, snapshot.section.categoryId)
                }
            }
        }

        override suspend fun moveTaskToSection(
            taskId: Long,
            sectionId: Long?,
            index: Int,
        ): Boolean =
            database.withTransaction {
                val task = taskDao.getTaskById(taskId)
                if (task == null || task.parentTaskId != null) return@withTransaction false
                if (sectionId != null && sectionDao.getSectionById(sectionId)?.categoryId != task.categoryId) {
                    return@withTransaction false
                }
                val others =
                    taskDao
                        .getActiveTopLevelTasksInSection(task.categoryId, sectionId)
                        .filterNot { it.id == taskId }
                val targetIndex = index.coerceIn(0, others.size)
                val prev = others.getOrNull(targetIndex - 1)?.rank
                val next = others.getOrNull(targetIndex)?.rank
                val candidate = FractionalRank.tryBetweenOrNull(prev, next)
                if (candidate != null) {
                    taskDao.updateTaskSectionAndRank(taskId, sectionId, candidate)
                } else {
                    val ordered = others.toMutableList().apply { add(targetIndex, task) }
                    val ranks = FractionalRank.rebalanceSlice(ordered.map { it.rank }, ordered.size)
                    ordered.zip(ranks).forEach { (entity, newRank) ->
                        if (entity.id == taskId || entity.rank != newRank) {
                            taskDao.updateTaskSectionAndRank(entity.id, sectionId, newRank)
                        }
                    }
                }
                true
            }

        private companion object {
            const val TABLE_TASK_SECTIONS = "task_sections"
        }
    }
