package com.mandrecode.tempo.features.tasks.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.local.InMemoryTempoDatabaseRule
import com.mandrecode.tempo.features.tasks.data.mapper.toEntity
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CategoryRepositoryRoomIntegrationTest {
    @get:Rule
    val databaseRule = InMemoryTempoDatabaseRule()

    private lateinit var repository: CategoryRepositoryImpl

    @Before
    fun setUp() {
        repository =
            CategoryRepositoryImpl(
                databaseRule.database.categoryDao(),
                databaseRule.database.taskDao(),
                databaseRule.database.taskSectionDao(),
                databaseRule.database,
                Dispatchers.IO,
            )
    }

    @Test
    fun insertAndFetchCategory_roundTripsThroughRoom() =
        runTest {
            val insertedId =
                repository.insertCategory(
                    Category(
                        name = "Work",
                        color = "blue",
                        icon = "work",
                        rank = "a3",
                    ),
                )

            val fetched = repository.getCategoryById(insertedId)

            assertThat(fetched).isNotNull()
            assertThat(fetched!!.name).isEqualTo("Work")
            assertThat(fetched.color).isEqualTo("blue")
            assertThat(fetched.icon).isEqualTo("work")
            assertThat(fetched.rank).isEqualTo("a3")
        }

    @Test
    fun updateAndSetDefaultCategory_persistsChanges() =
        runTest {
            val firstId = repository.insertCategory(Category(name = "Inbox", rank = "a1"))
            val secondId = repository.insertCategory(Category(name = "Personal", rank = "a2"))

            repository.updateCategory(Category(id = secondId, name = "Personal+", color = "green", isDefault = false, rank = "a5"))
            repository.setDefaultCategory(secondId)

            val all = repository.getAllCategories().first()
            val updatedSecond = all.first { it.id == secondId }
            val updatedFirst = all.first { it.id == firstId }

            assertThat(updatedSecond.name).isEqualTo("Personal+")
            assertThat(updatedSecond.color).isEqualTo("green")
            assertThat(updatedSecond.isDefault).isTrue()
            assertThat(updatedFirst.isDefault).isFalse()
            assertThat(repository.getMaxRank()).isEqualTo("a5")
        }

    @Test
    fun deleteAndRestoreCategory_preservesTasksAndStableIds() =
        runTest {
            val categoryId = repository.insertCategory(Category(name = "Work"))
            val taskId =
                databaseRule.database.taskDao().insertTask(
                    Task(title = "Report", description = "", categoryId = categoryId).toEntity(),
                )
            val category = requireNotNull(repository.getCategoryById(categoryId))

            val snapshot = repository.deleteCategoryWithSnapshot(category)
            assertThat(repository.getCategoryById(categoryId)).isNull()

            repository.restoreDeletedCategory(snapshot)
            repository.restoreDeletedCategory(snapshot)

            assertThat(repository.getCategoryById(categoryId)).isEqualTo(category)
            assertThat(
                databaseRule.database
                    .taskDao()
                    .getTaskById(taskId)
                    ?.categoryId,
            ).isEqualTo(categoryId)
        }

    @Test
    fun restoreDeletedCategory_reusedCategoryIdDoesNotOverwriteNewerRow() =
        runTest {
            val categoryId = repository.insertCategory(Category(name = "Deleted"))
            val taskId =
                databaseRule.database.taskDao().insertTask(
                    Task(title = "Report", description = "", categoryId = categoryId).toEntity(),
                )
            val snapshot = repository.deleteCategoryWithSnapshot(requireNotNull(repository.getCategoryById(categoryId)))
            repository.insertCategory(Category(id = categoryId, name = "Unrelated"))

            val result = runCatching { repository.restoreDeletedCategory(snapshot) }

            assertThat(result.isFailure).isTrue()
            assertThat(repository.getCategoryById(categoryId)?.name).isEqualTo("Unrelated")
            assertThat(databaseRule.database.taskDao().getTaskById(taskId)).isNull()
        }

    @Test
    fun restoreDeletedCategory_afterTombstoneSynced_mintsFreshUidsAndKeepsIdsAndTombstones() =
        runTest {
            val categoryId = repository.insertCategory(Category(name = "Work", sectionsEnabled = true))
            val sectionId =
                databaseRule.database.taskSectionDao().insertSection(
                    com.mandrecode.tempo.core.data.entity
                        .TaskSectionEntity(categoryId = categoryId, name = "Todo"),
                )
            val taskId =
                databaseRule.database.taskDao().insertTask(
                    Task(title = "Ship", description = "", categoryId = categoryId, sectionId = sectionId).toEntity(),
                )
            val category = requireNotNull(repository.getCategoryById(categoryId))
            val oldSectionUid =
                databaseRule.database
                    .taskSectionDao()
                    .getSectionById(sectionId)!!
                    .uid
            val oldTaskUid =
                databaseRule.database
                    .taskDao()
                    .getTaskById(taskId)!!
                    .uid

            val snapshot = repository.deleteCategoryWithSnapshot(category)
            val tombstoneDao = databaseRule.database.tombstoneDao()
            val syncedAt = 1_700_000_000_000L
            tombstoneDao.markSynced(category.uid, "categories", syncedAt)
            tombstoneDao.markSynced(oldSectionUid, "task_sections", syncedAt)
            tombstoneDao.markSynced(oldTaskUid, "tasks", syncedAt)

            repository.restoreDeletedCategory(snapshot)

            val restoredCat = requireNotNull(repository.getCategoryById(categoryId))
            val restoredSec = requireNotNull(databaseRule.database.taskSectionDao().getSectionById(sectionId))
            val restoredTask = requireNotNull(databaseRule.database.taskDao().getTaskById(taskId))
            assertThat(restoredCat.uid).isNotEqualTo(category.uid)
            assertThat(restoredSec.uid).isNotEqualTo(oldSectionUid)
            assertThat(restoredSec.categoryId).isEqualTo(categoryId)
            assertThat(restoredTask.uid).isNotEqualTo(oldTaskUid)
            assertThat(restoredTask.categoryId).isEqualTo(categoryId)
            assertThat(restoredTask.sectionId).isEqualTo(sectionId)
            assertThat(tombstoneDao.isSynced(category.uid, "categories")).isTrue()
            assertThat(tombstoneDao.isSynced(oldSectionUid, "task_sections")).isTrue()
            assertThat(tombstoneDao.isSynced(oldTaskUid, "tasks")).isTrue()
            val journalUids =
                databaseRule.database
                    .pendingChangeDao()
                    .getAll()
                    .map { it.uid to it.operation }
            assertThat(journalUids).containsAtLeast(
                restoredCat.uid to com.mandrecode.tempo.core.data.entity.PendingChangeEntity.OPERATION_UPSERT,
                restoredSec.uid to com.mandrecode.tempo.core.data.entity.PendingChangeEntity.OPERATION_UPSERT,
                restoredTask.uid to com.mandrecode.tempo.core.data.entity.PendingChangeEntity.OPERATION_UPSERT,
            )
        }
}
