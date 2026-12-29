package com.mandrecode.tempo.features.tasks.data.repository

import androidx.room.withTransaction
import com.mandrecode.tempo.core.data.RestoreConflictException
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.data.insertOrVerifyRestoredEntity
import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.core.data.local.dao.CategoryDao
import com.mandrecode.tempo.core.data.local.dao.TaskDao
import com.mandrecode.tempo.core.data.local.dao.TaskSectionDao
import com.mandrecode.tempo.core.data.local.dao.TombstoneDao
import com.mandrecode.tempo.core.data.local.dao.chunkedFlatMap
import com.mandrecode.tempo.core.di.IoDispatcher
import com.mandrecode.tempo.core.domain.model.UNSET_TIMESTAMP
import com.mandrecode.tempo.features.tasks.data.mapper.toDomain
import com.mandrecode.tempo.features.tasks.data.mapper.toEntity
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.CategoryDeletionSnapshot
import com.mandrecode.tempo.features.tasks.domain.repository.CategoryRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject

class CategoryRepositoryImpl
    @Inject
    constructor(
        private val categoryDao: CategoryDao,
        private val taskDao: TaskDao,
        private val sectionDao: TaskSectionDao,
        private val database: TempoDatabase,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : CategoryRepository {
        override fun getAllCategories() =
            categoryDao
                .getAllCategories()
                .distinctUntilChanged()
                .map { list -> list.map { it.toDomain() } }
                .distinctUntilChanged()
                .flowOn(ioDispatcher)

        override suspend fun getCategoryById(id: Long) = categoryDao.getCategoryById(id)?.toDomain()

        override suspend fun insertCategory(category: Category) = categoryDao.insertCategory(category.toEntity())

        override suspend fun updateCategory(category: Category) = categoryDao.updateCategory(category.toEntity())

        override suspend fun updateCategories(categories: List<Category>) {
            val entities = categories.map { it.toEntity() }
            categoryDao.updateCategories(entities)
        }

        override suspend fun getCategoryCount() = categoryDao.getCategoryCount()

        override suspend fun deleteCategory(category: Category) = categoryDao.deleteCategory(category.toEntity())

        override suspend fun deleteCategoryWithSnapshot(category: Category): CategoryDeletionSnapshot =
            database.withTransaction {
                val persistedCategory = requireNotNull(categoryDao.getCategoryById(category.id))
                val tasks = taskDao.getTasksByCategoryId(category.id)
                val sections = sectionDao.getSectionsByCategorySync(category.id)
                taskDao.deleteTasksByCategoryId(category.id)
                sectionDao.deleteSectionsByCategory(category.id)
                categoryDao.deleteCategoryById(category.id)
                CategoryDeletionSnapshot(
                    category = persistedCategory.toDomain(),
                    tasks = tasks.map { it.toDomain() },
                    sections = sections.map { it.toDomain() },
                )
            }

        override suspend fun restoreDeletedCategory(snapshot: CategoryDeletionSnapshot) {
            database.withTransaction {
                val tombstoneDao = database.tombstoneDao()
                val rawCategory = snapshot.category.toEntity()
                val existingCategory = categoryDao.getCategoryById(snapshot.category.id)
                val categorySynced =
                    existingCategory == null &&
                        rawCategory.uid.isNotEmpty() &&
                        tombstoneDao.isSynced(rawCategory.uid, TABLE_CATEGORIES)
                val categoryEntity =
                    if (categorySynced) {
                        rawCategory.copy(
                            uid = UUID.randomUUID().toString(),
                            createdAt = UNSET_TIMESTAMP,
                            updatedAt = UNSET_TIMESTAMP,
                        )
                    } else {
                        rawCategory
                    }
                insertOrVerifyRestoredEntity(
                    existing = existingCategory,
                    snapshot = categoryEntity,
                    recordDescription = "category ${snapshot.category.id}",
                ) {
                    categoryDao.insertCategory(categoryEntity)
                }
                restoreCategorySections(snapshot, tombstoneDao)
                restoreCategoryTasks(snapshot, tombstoneDao)
            }
        }

        private suspend fun restoreCategorySections(
            snapshot: CategoryDeletionSnapshot,
            tombstoneDao: TombstoneDao,
        ) {
            if (snapshot.sections.isEmpty()) return
            val sectionEntities = snapshot.sections.map { it.toEntity() }
            val existingSections =
                sectionEntities
                    .map { it.id }
                    .chunkedFlatMap { ids -> sectionDao.getSectionsByIds(ids) }
                    .associateBy { it.id }
            val sectionsToInsert = mutableListOf<TaskSectionEntity>()
            sectionEntities.forEach { entity ->
                val existing = existingSections[entity.id]
                val synced =
                    existing == null &&
                        entity.uid.isNotEmpty() &&
                        tombstoneDao.isSynced(entity.uid, TABLE_TASK_SECTIONS)
                val candidate =
                    if (synced) {
                        entity.copy(
                            uid = UUID.randomUUID().toString(),
                            createdAt = UNSET_TIMESTAMP,
                            updatedAt = UNSET_TIMESTAMP,
                        )
                    } else {
                        entity
                    }
                when {
                    existing == null -> sectionsToInsert += candidate
                    existing != entity -> throw RestoreConflictException("section ${entity.id}")
                }
            }
            if (sectionsToInsert.isNotEmpty()) {
                sectionDao.insertSections(sectionsToInsert)
            }
        }

        private suspend fun restoreCategoryTasks(
            snapshot: CategoryDeletionSnapshot,
            tombstoneDao: TombstoneDao,
        ) {
            if (snapshot.tasks.isEmpty()) return
            val taskEntities = snapshot.tasks.sortedParentFirst().map { it.toEntity() }
            val existingTasks =
                taskEntities
                    .map { it.id }
                    .chunkedFlatMap { ids -> taskDao.getTasksByIds(ids) }
                    .associateBy { it.id }
            val tasksToInsert = mutableListOf<TaskEntity>()
            taskEntities.forEach { entity ->
                val existing = existingTasks[entity.id]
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
                    existing == null -> tasksToInsert += candidate
                    existing != entity -> throw RestoreConflictException("task ${entity.id}")
                }
            }
            if (tasksToInsert.isNotEmpty()) {
                taskDao.insertTasks(tasksToInsert)
            }
        }

        override suspend fun deleteCategoryById(id: Long) = categoryDao.deleteCategoryById(id)

        override suspend fun getCategoryByName(name: String) = categoryDao.getCategoryByName(name)?.toDomain()

        override suspend fun clearAllDefaults() = categoryDao.clearAllDefaults()

        override suspend fun setDefaultCategory(id: Long) = categoryDao.setDefaultCategory(id)

        override suspend fun getMaxRank(): String? = categoryDao.getMaxRank()

        private companion object {
            const val TABLE_CATEGORIES = "categories"
            const val TABLE_TASK_SECTIONS = "task_sections"
            const val TABLE_TASKS = "tasks"
        }
    }
