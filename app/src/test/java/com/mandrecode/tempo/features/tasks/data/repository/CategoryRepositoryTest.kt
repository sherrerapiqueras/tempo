package com.mandrecode.tempo.features.tasks.data.repository

import androidx.room.withTransaction
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.core.data.local.dao.CategoryDao
import com.mandrecode.tempo.core.data.local.dao.TaskDao
import com.mandrecode.tempo.core.data.local.dao.TaskSectionDao
import com.mandrecode.tempo.core.domain.model.UNSET_TIMESTAMP
import com.mandrecode.tempo.features.tasks.data.mapper.toEntity
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.CategoryDeletionSnapshot
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.model.TaskSection
import com.mandrecode.tempo.features.tasks.domain.repository.CategoryRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test

class CategoryRepositoryTest {
    private lateinit var categoryDao: CategoryDao
    private lateinit var taskDao: TaskDao
    private lateinit var sectionDao: TaskSectionDao
    private lateinit var database: TempoDatabase
    private lateinit var repository: CategoryRepository

    @Before
    fun setUp() {
        categoryDao = mockk(relaxed = true)
        taskDao = mockk(relaxed = true)
        sectionDao = mockk(relaxed = true)
        database = mockk(relaxed = true)
        mockkStatic("androidx.room.RoomDatabaseKt")
        @Suppress("UNCHECKED_CAST")
        coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
            (args[1] as (suspend () -> Any?)).invoke()
        }
        repository = CategoryRepositoryImpl(categoryDao, taskDao, sectionDao, database, Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        unmockkStatic("androidx.room.RoomDatabaseKt")
    }

    @Test
    fun `deleteCategoryWithSnapshot captures category and tasks before deleting`() =
        runTest {
            val category = Category(id = 4L, name = "Work")
            val task = TaskEntity(id = 40L, title = "Task", description = "", categoryId = 4L)
            coEvery { categoryDao.getCategoryById(4L) } returns CategoryEntity(id = 4L, name = "Work")
            coEvery { taskDao.getTasksByCategoryId(4L) } returns listOf(task)

            val result = repository.deleteCategoryWithSnapshot(category)

            assertThat(result.category).isEqualTo(category)
            assertThat(result.tasks.map(Task::id)).containsExactly(40L)
            coVerifyOrder {
                taskDao.deleteTasksByCategoryId(4L)
                categoryDao.deleteCategoryById(4L)
            }
        }

    @Test
    fun `restoreDeletedCategory inserts missing category and accepts matching tasks parent first`() =
        runTest {
            val category = Category(id = 5L, name = "Restored")
            val root = Task(id = 50L, title = "Root", description = "", categoryId = 5L)
            val child = Task(id = 51L, title = "Child", description = "", categoryId = 5L, parentTaskId = 50L)
            val grandchild =
                Task(id = 52L, title = "Grandchild", description = "", categoryId = 5L, parentTaskId = 51L)
            coEvery { categoryDao.getCategoryById(5L) } returns null
            coEvery { taskDao.getTasksByIds(listOf(50L, 51L, 52L)) } returns
                listOf(
                    TaskEntity(id = 51L, title = "Child", description = "", categoryId = 5L, parentTaskId = 50L),
                )

            repository.restoreDeletedCategory(CategoryDeletionSnapshot(category, listOf(grandchild, child, root)))

            coVerify { categoryDao.insertCategory(CategoryEntity(id = 5L, name = "Restored")) }
            coVerify(exactly = 1) { taskDao.getTasksByIds(listOf(50L, 51L, 52L)) }
            coVerify {
                taskDao.insertTasks(
                    listOf(
                        TaskEntity(id = 50L, title = "Root", description = "", categoryId = 5L),
                        TaskEntity(
                            id = 52L,
                            title = "Grandchild",
                            description = "",
                            categoryId = 5L,
                            parentTaskId = 51L,
                        ),
                    ),
                )
            }
            coVerify(exactly = 0) { taskDao.updateTask(any()) }
        }

    @Test
    fun `restoreDeletedCategory rejects a reused category id`() =
        runTest {
            val snapshot = CategoryDeletionSnapshot(Category(id = 5L, name = "Deleted"), emptyList())
            coEvery { categoryDao.getCategoryById(5L) } returns CategoryEntity(id = 5L, name = "Unrelated")

            val result = runCatching { repository.restoreDeletedCategory(snapshot) }

            assertThat(result.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
            coVerify(exactly = 0) { categoryDao.updateCategory(any()) }
        }

    @Test
    fun `restoreDeletedCategory rejects a reused task id`() =
        runTest {
            val category = Category(id = 5L, name = "Restored")
            val task = Task(id = 50L, title = "Deleted", description = "", categoryId = 5L)
            coEvery { categoryDao.getCategoryById(5L) } returns CategoryEntity(id = 5L, name = "Restored")
            coEvery { taskDao.getTasksByIds(listOf(50L)) } returns
                listOf(TaskEntity(id = 50L, title = "Unrelated", description = "", categoryId = 5L))

            val result =
                runCatching {
                    repository.restoreDeletedCategory(CategoryDeletionSnapshot(category, listOf(task)))
                }

            assertThat(result.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
            coVerify(exactly = 0) { taskDao.updateTask(any()) }
        }

    @Test
    fun `getAllCategories delegates to dao`() =
        runTest {
            val entities =
                listOf(
                    CategoryEntity(id = 1, name = "Work"),
                    CategoryEntity(id = 2, name = "Personal"),
                )
            val expected =
                listOf(
                    Category(id = 1, name = "Work"),
                    Category(id = 2, name = "Personal"),
                )
            every { categoryDao.getAllCategories() } returns flowOf(entities)

            val result = repository.getAllCategories().first()
            assertThat(result).isEqualTo(expected)
        }

    @Test
    fun `getCategoryById delegates to dao`() =
        runTest {
            val entity = CategoryEntity(id = 1, name = "Work")
            coEvery { categoryDao.getCategoryById(1) } returns entity

            val result = repository.getCategoryById(1)
            assertThat(result).isEqualTo(Category(id = 1, name = "Work"))
        }

    @Test
    fun `getCategoryById returns null for non-existent id`() =
        runTest {
            coEvery { categoryDao.getCategoryById(999) } returns null

            val result = repository.getCategoryById(999)
            assertThat(result).isNull()
        }

    @Test
    fun `insertCategory delegates to dao and returns id`() =
        runTest {
            val category = Category(name = "New Category")
            coEvery { categoryDao.insertCategory(CategoryEntity(name = "New Category")) } returns 5L

            val result = repository.insertCategory(category)
            assertThat(result).isEqualTo(5L)
        }

    @Test
    fun `updateCategory delegates to dao`() =
        runTest {
            val category = Category(id = 1, name = "Updated")
            repository.updateCategory(category)
            coVerify { categoryDao.updateCategory(CategoryEntity(id = 1, name = "Updated")) }
        }

    @Test
    fun `deleteCategory delegates to dao`() =
        runTest {
            val category = Category(id = 1, name = "Work")
            repository.deleteCategory(category)
            coVerify { categoryDao.deleteCategory(CategoryEntity(id = 1, name = "Work")) }
        }

    @Test
    fun `deleteCategoryById delegates to dao`() =
        runTest {
            repository.deleteCategoryById(1)
            coVerify { categoryDao.deleteCategoryById(1) }
        }

    @Test
    fun `getCategoryByName delegates to dao`() =
        runTest {
            val entity = CategoryEntity(id = 1, name = "Work")
            coEvery { categoryDao.getCategoryByName("Work") } returns entity

            val result = repository.getCategoryByName("Work")
            assertThat(result).isEqualTo(Category(id = 1, name = "Work"))
        }

    @Test
    fun `deleteCategoryWithSnapshot captures and deletes the category's sections`() =
        runTest {
            val category = Category(id = 3L, name = "S&V")
            coEvery { categoryDao.getCategoryById(3L) } returns category.toEntity()
            coEvery { sectionDao.getSectionsByCategorySync(3L) } returns
                listOf(TaskSectionEntity(id = 8L, categoryId = 3L, name = "Cat", rank = "a0"))

            val result = repository.deleteCategoryWithSnapshot(category)

            assertThat(result.sections)
                .containsExactly(TaskSection(id = 8L, categoryId = 3L, name = "Cat", rank = "a0"))
            coVerify { sectionDao.deleteSectionsByCategory(3L) }
        }

    @Test
    fun `restoreDeletedCategory restores sections before tasks`() =
        runTest {
            val category = Category(id = 3L, name = "S&V")
            val section = TaskSection(id = 8L, categoryId = 3L, name = "Cat", rank = "a0")
            val task = Task(id = 20L, title = "Buy litter", description = "", categoryId = 3L, sectionId = 8L)
            coEvery { categoryDao.getCategoryById(3L) } returns null
            coEvery { sectionDao.getSectionsByIds(listOf(8L)) } returns emptyList()
            coEvery { taskDao.getTasksByIds(listOf(20L)) } returns emptyList()

            repository.restoreDeletedCategory(CategoryDeletionSnapshot(category, listOf(task), listOf(section)))

            coVerifyOrder {
                sectionDao.insertSections(
                    listOf(TaskSectionEntity(id = 8L, categoryId = 3L, name = "Cat", rank = "a0")),
                )
                taskDao.insertTasks(match { it.single().id == 20L && it.single().sectionId == 8L })
            }
        }

    @Test
    fun `restoreDeletedCategory rejects a reused section id`() =
        runTest {
            val category = Category(id = 3L, name = "S&V")
            val section = TaskSection(id = 8L, categoryId = 3L, name = "Cat", rank = "a0")
            coEvery { categoryDao.getCategoryById(3L) } returns CategoryEntity(id = 3L, name = "S&V")
            coEvery { sectionDao.getSectionsByIds(listOf(8L)) } returns
                listOf(TaskSectionEntity(id = 8L, categoryId = 3L, name = "Unrelated", rank = "a0"))

            val result =
                runCatching {
                    repository.restoreDeletedCategory(CategoryDeletionSnapshot(category, emptyList(), listOf(section)))
                }

            assertThat(result.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
            coVerify(exactly = 0) { sectionDao.insertSections(any()) }
        }

    @Test
    fun `restoreDeletedCategory preserves uids when tombstones are unsynced`() =
        runTest {
            val catUid = "11111111-1111-4111-8111-111111111111"
            val secUid = "22222222-2222-4222-8222-222222222222"
            val taskUid = "33333333-3333-4333-8333-333333333333"
            val category = Category(id = 3L, name = "Work", uid = catUid)
            val section = TaskSection(id = 8L, categoryId = 3L, name = "Todo", rank = "a0", uid = secUid)
            val task =
                Task(id = 20L, title = "Ship", description = "", categoryId = 3L, sectionId = 8L, uid = taskUid)
            coEvery { categoryDao.getCategoryById(3L) } returns null
            coEvery { sectionDao.getSectionsByIds(listOf(8L)) } returns emptyList()
            coEvery { taskDao.getTasksByIds(listOf(20L)) } returns emptyList()
            coEvery { database.tombstoneDao().isSynced(any(), any()) } returns false

            repository.restoreDeletedCategory(CategoryDeletionSnapshot(category, listOf(task), listOf(section)))

            coVerify { categoryDao.insertCategory(match { it.id == 3L && it.uid == catUid }) }
            coVerify { sectionDao.insertSections(match { it.single().id == 8L && it.single().uid == secUid }) }
            coVerify { taskDao.insertTasks(match { it.single().id == 20L && it.single().uid == taskUid }) }
        }

    @Test
    fun `restoreDeletedCategory mints fresh uuid4 uids when tombstones are synced while keeping ids and fks`() =
        runTest {
            val catUid = "11111111-1111-4111-8111-111111111111"
            val secUid = "22222222-2222-4222-8222-222222222222"
            val taskUid = "33333333-3333-4333-8333-333333333333"
            val category = Category(id = 3L, name = "Work", uid = catUid, createdAt = 1_000L, updatedAt = 2_000L)
            val section =
                TaskSection(
                    id = 8L,
                    categoryId = 3L,
                    name = "Todo",
                    rank = "a0",
                    uid = secUid,
                    createdAt = 1_000L,
                    updatedAt = 2_000L,
                )
            val task =
                Task(
                    id = 20L,
                    title = "Ship",
                    description = "",
                    categoryId = 3L,
                    sectionId = 8L,
                    uid = taskUid,
                    spawnEpoch = 4,
                    createdAt = 1_000L,
                    updatedAt = 2_000L,
                )
            stubSyncedCategorySnapshot(catUid, secUid, taskUid)
            val catSlot = slot<CategoryEntity>()
            val secSlot = slot<List<TaskSectionEntity>>()
            val taskSlot = slot<List<TaskEntity>>()

            repository.restoreDeletedCategory(CategoryDeletionSnapshot(category, listOf(task), listOf(section)))

            coVerify { categoryDao.insertCategory(capture(catSlot)) }
            coVerify { sectionDao.insertSections(capture(secSlot)) }
            coVerify { taskDao.insertTasks(capture(taskSlot)) }
            assertFreshCategoryEntity(catSlot.captured, catUid)
            assertFreshSectionEntity(secSlot.captured.single(), secUid)
            assertFreshTaskEntity(taskSlot.captured.single(), taskUid)
        }

    private fun stubSyncedCategorySnapshot(
        catUid: String,
        secUid: String,
        taskUid: String,
    ) {
        coEvery { categoryDao.getCategoryById(3L) } returns null
        coEvery { sectionDao.getSectionsByIds(listOf(8L)) } returns emptyList()
        coEvery { taskDao.getTasksByIds(listOf(20L)) } returns emptyList()
        coEvery { database.tombstoneDao().isSynced(catUid, "categories") } returns true
        coEvery { database.tombstoneDao().isSynced(secUid, "task_sections") } returns true
        coEvery { database.tombstoneDao().isSynced(taskUid, "tasks") } returns true
    }

    private fun assertFreshCategoryEntity(
        entity: CategoryEntity,
        oldUid: String,
    ) {
        assertThat(entity.id).isEqualTo(3L)
        assertThat(entity.uid).isNotEqualTo(oldUid)
        assertThat(entity.uid).matches(UUID_V4_PATTERN)
        assertThat(entity.createdAt).isEqualTo(UNSET_TIMESTAMP)
        assertThat(entity.updatedAt).isEqualTo(UNSET_TIMESTAMP)
    }

    private fun assertFreshSectionEntity(
        entity: TaskSectionEntity,
        oldUid: String,
    ) {
        assertThat(entity.id).isEqualTo(8L)
        assertThat(entity.categoryId).isEqualTo(3L)
        assertThat(entity.uid).isNotEqualTo(oldUid)
        assertThat(entity.uid).matches(UUID_V4_PATTERN)
        assertThat(entity.createdAt).isEqualTo(UNSET_TIMESTAMP)
        assertThat(entity.updatedAt).isEqualTo(UNSET_TIMESTAMP)
    }

    private fun assertFreshTaskEntity(
        entity: TaskEntity,
        oldUid: String,
    ) {
        assertThat(entity.id).isEqualTo(20L)
        assertThat(entity.categoryId).isEqualTo(3L)
        assertThat(entity.sectionId).isEqualTo(8L)
        assertThat(entity.uid).isNotEqualTo(oldUid)
        assertThat(entity.uid).matches(UUID_V4_PATTERN)
        assertThat(entity.createdAt).isEqualTo(UNSET_TIMESTAMP)
        assertThat(entity.updatedAt).isEqualTo(UNSET_TIMESTAMP)
        assertThat(entity.spawnEpoch).isEqualTo(0)
    }

    private companion object {
        const val UUID_V4_PATTERN = "^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$"
    }
}
