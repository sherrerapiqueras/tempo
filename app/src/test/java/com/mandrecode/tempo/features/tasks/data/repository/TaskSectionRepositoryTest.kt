package com.mandrecode.tempo.features.tasks.data.repository

import androidx.room.withTransaction
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.core.data.local.dao.TaskDao
import com.mandrecode.tempo.core.data.local.dao.TaskSectionDao
import com.mandrecode.tempo.core.data.local.dao.TombstoneDao
import com.mandrecode.tempo.core.domain.model.UNSET_TIMESTAMP
import com.mandrecode.tempo.core.domain.util.FractionalRank
import com.mandrecode.tempo.features.tasks.domain.model.SectionDeletionSnapshot
import com.mandrecode.tempo.features.tasks.domain.model.TaskSection
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test

class TaskSectionRepositoryTest {
    private lateinit var sectionDao: TaskSectionDao
    private lateinit var taskDao: TaskDao
    private lateinit var tombstoneDao: TombstoneDao
    private lateinit var database: TempoDatabase
    private lateinit var repository: TaskSectionRepositoryImpl

    @Before
    fun setUp() {
        sectionDao = mockk(relaxed = true)
        taskDao = mockk(relaxed = true)
        tombstoneDao = mockk(relaxed = true)
        database = mockk(relaxed = true)
        coEvery { database.tombstoneDao() } returns tombstoneDao
        coEvery { tombstoneDao.isSynced(any(), any()) } returns false
        mockkStatic("androidx.room.RoomDatabaseKt")
        @Suppress("UNCHECKED_CAST")
        coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
            (args[1] as (suspend () -> Any?)).invoke()
        }
        repository = TaskSectionRepositoryImpl(sectionDao, taskDao, database, Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        unmockkStatic("androidx.room.RoomDatabaseKt")
    }

    @Test
    fun `createSection appends after the last section of the category`() =
        runTest {
            coEvery { sectionDao.getSectionsByCategorySync(3L) } returns
                listOf(TaskSectionEntity(id = 1L, categoryId = 3L, name = "A", rank = "a2"))
            coEvery { sectionDao.insertSection(any()) } returns 12L

            val id = repository.createSection(3L, "Garden")

            assertThat(id).isEqualTo(12L)
            val slot = slot<TaskSectionEntity>()
            coVerify { sectionDao.insertSection(capture(slot)) }
            assertThat(slot.captured.rank).isGreaterThan("a2")
        }

    @Test
    fun `createSection after a section inserts a midpoint rank without rewriting siblings`() =
        runTest {
            coEvery { sectionDao.getSectionsByCategorySync(3L) } returns
                listOf(
                    TaskSectionEntity(id = 1L, categoryId = 3L, name = "S1", rank = "a0"),
                    TaskSectionEntity(id = 2L, categoryId = 3L, name = "S2", rank = "a1"),
                    TaskSectionEntity(id = 3L, categoryId = 3L, name = "S3", rank = "a2"),
                )
            coEvery { sectionDao.insertSection(any()) } returns 12L

            repository.createSection(3L, "Garden", afterSectionId = 1L)

            val slot = slot<TaskSectionEntity>()
            coVerify(exactly = 1) { sectionDao.insertSection(capture(slot)) }
            coVerify(exactly = 0) { sectionDao.updateRank(any(), any()) }
            assertThat(slot.captured.rank).isGreaterThan("a0")
            assertThat(slot.captured.rank).isLessThan("a1")
        }

    @Test
    fun `createSection after colliding section rebalances siblings before inserting once`() =
        runTest {
            coEvery { sectionDao.getSectionsByCategorySync(3L) } returns
                listOf(
                    TaskSectionEntity(id = 1L, categoryId = 3L, name = "S1", rank = "a0"),
                    TaskSectionEntity(id = 2L, categoryId = 3L, name = "S2", rank = "a0"),
                )
            coEvery { sectionDao.insertSection(any()) } returns 12L

            val id = repository.createSection(3L, "Middle", afterSectionId = 1L)

            assertThat(id).isEqualTo(12L)
            val insertedSlot = slot<TaskSectionEntity>()
            coVerify(exactly = 1) { sectionDao.insertSection(capture(insertedSlot)) }
            coVerify(exactly = 0) { sectionDao.getSectionById(12L) }
            coVerify(exactly = 0) { sectionDao.updateRank(12L, any()) }
            val rankSlot = slot<String>()
            coVerify(exactly = 1) { sectionDao.updateRank(2L, capture(rankSlot)) }
            assertThat(insertedSlot.captured.rank).isGreaterThan("a0")
            assertThat(insertedSlot.captured.rank).isLessThan(rankSlot.captured)
        }

    @Test
    fun `createSection starts at first key in a category without sections`() =
        runTest {
            coEvery { sectionDao.getSectionsByCategorySync(3L) } returns emptyList()

            repository.createSection(3L, "Cat")

            coVerify {
                sectionDao.insertSection(
                    TaskSectionEntity(categoryId = 3L, name = "Cat", rank = FractionalRank.FIRST_KEY),
                )
            }
        }

    @Test
    fun `updateRanks writes every entry in the map`() =
        runTest {
            repository.updateRanks(linkedMapOf(5L to "a0", 4L to "a1"))

            coVerifyOrder {
                sectionDao.updateRank(5L, "a0")
                sectionDao.updateRank(4L, "a1")
            }
        }

    @Test
    fun `deleteSectionWithSnapshot unsections tasks before deleting the section`() =
        runTest {
            val section = TaskSectionEntity(id = 8L, categoryId = 3L, name = "Shopping", rank = "a1")
            coEvery { sectionDao.getSectionById(8L) } returns section
            coEvery { taskDao.getTopLevelTaskIdsInSection(8L) } returns listOf(20L, 21L)

            val snapshot = repository.deleteSectionWithSnapshot(8L)

            assertThat(snapshot).isEqualTo(
                SectionDeletionSnapshot(
                    TaskSection(id = 8L, categoryId = 3L, name = "Shopping", rank = "a1"),
                    listOf(20L, 21L),
                ),
            )
            coVerifyOrder {
                taskDao.clearSection(8L)
                sectionDao.deleteSection(section)
            }
        }

    @Test
    fun `deleteSectionWithSnapshot returns null for a missing section`() =
        runTest {
            coEvery { sectionDao.getSectionById(8L) } returns null

            assertThat(repository.deleteSectionWithSnapshot(8L)).isNull()
            coVerify(exactly = 0) { taskDao.clearSection(any()) }
        }

    @Test
    fun `restoreDeletedSection keeps original uid when tombstone is unsynced`() =
        runTest {
            val section = TaskSection(id = 8L, categoryId = 3L, name = "Shopping", rank = "a1", uid = "old-uid")
            coEvery { sectionDao.getSectionById(8L) } returns null
            coEvery { tombstoneDao.isSynced("old-uid", "task_sections") } returns false

            repository.restoreDeletedSection(SectionDeletionSnapshot(section, listOf(20L, 21L)))

            coVerifyOrder {
                sectionDao.insertSection(
                    TaskSectionEntity(id = 8L, categoryId = 3L, name = "Shopping", rank = "a1", uid = "old-uid"),
                )
                taskDao.assignSection(listOf(20L, 21L), 8L, 3L)
            }
        }

    @Test
    fun `restoreDeletedSection mints fresh uid when tombstone is already synced`() =
        runTest {
            val section =
                TaskSection(
                    id = 8L,
                    categoryId = 3L,
                    name = "Shopping",
                    rank = "a1",
                    uid = "old-uid",
                    createdAt = 1_000L,
                    updatedAt = 2_000L,
                )
            coEvery { sectionDao.getSectionById(8L) } returns null
            coEvery { tombstoneDao.isSynced("old-uid", "task_sections") } returns true

            repository.restoreDeletedSection(SectionDeletionSnapshot(section, listOf(20L, 21L)))

            val slot = slot<TaskSectionEntity>()
            coVerify { sectionDao.insertSection(capture(slot)) }
            assertThat(slot.captured.id).isEqualTo(8L)
            assertThat(slot.captured.uid).isNotEqualTo("old-uid")
            assertThat(slot.captured.uid).isNotEmpty()
            assertThat(slot.captured.createdAt).isEqualTo(UNSET_TIMESTAMP)
            assertThat(slot.captured.updatedAt).isEqualTo(UNSET_TIMESTAMP)
            coVerify { taskDao.assignSection(listOf(20L, 21L), 8L, 3L) }
        }

    @Test
    fun `moveTaskToSection collision rebalance stays bounded within existing rank gap`() =
        runTest {
            val moving = task(id = 30L, sectionId = 9L, rank = "a5")
            coEvery { taskDao.getTaskById(30L) } returns moving
            coEvery { sectionDao.getSectionById(8L) } returns TaskSectionEntity(id = 8L, categoryId = 3L, name = "Cat")
            coEvery { taskDao.getActiveTopLevelTasksInSection(3L, 8L) } returns
                listOf(
                    task(id = 20L, sectionId = 8L, rank = "a5"),
                    task(id = 21L, sectionId = 8L, rank = "a5"),
                )

            val moved = repository.moveTaskToSection(30L, 8L, 1)

            assertThat(moved).isTrue()
            val ranks = mutableListOf<String>()
            val ids = mutableListOf<Long>()
            coVerify { taskDao.updateTaskSectionAndRank(capture(ids), 8L, capture(ranks)) }
            assertThat(ranks.all { it >= "a5" && it < "a6" }).isTrue()
        }

    @Test
    fun `moveTaskToSection inserts at the index updating only the moved task`() =
        runTest {
            val moving = task(id = 30L, sectionId = 9L, rank = "a7")
            coEvery { taskDao.getTaskById(30L) } returns moving
            coEvery { sectionDao.getSectionById(8L) } returns TaskSectionEntity(id = 8L, categoryId = 3L, name = "Cat")
            coEvery { taskDao.getActiveTopLevelTasksInSection(3L, 8L) } returns
                listOf(
                    task(id = 20L, sectionId = 8L, rank = "a0"),
                    task(id = 21L, sectionId = 8L, rank = "a1"),
                )

            val moved = repository.moveTaskToSection(30L, 8L, 1)

            assertThat(moved).isTrue()
            val slot = slot<String>()
            coVerify(exactly = 1) { taskDao.updateTaskSectionAndRank(30L, 8L, capture(slot)) }
            coVerify(exactly = 0) { taskDao.updateTaskSectionAndRank(20L, any(), any()) }
            coVerify(exactly = 0) { taskDao.updateTaskSectionAndRank(21L, any(), any()) }
            assertThat(slot.captured).isGreaterThan("a0")
            assertThat(slot.captured).isLessThan("a1")
        }

    @Test
    fun `moveTaskToSection to unsectioned clears the section`() =
        runTest {
            val moving = TaskEntity(id = 30L, title = "Cat food", description = "", categoryId = 3L, sectionId = 9L)
            coEvery { taskDao.getTaskById(30L) } returns moving
            coEvery { taskDao.getActiveTopLevelTasksInSection(3L, null) } returns emptyList()

            assertThat(repository.moveTaskToSection(30L, null, 0)).isTrue()
            coVerify { taskDao.updateTaskSectionAndRank(30L, null, FractionalRank.FIRST_KEY) }
        }

    @Test
    fun `moveTaskToSection rejects a section of another category`() =
        runTest {
            coEvery { taskDao.getTaskById(30L) } returns
                TaskEntity(id = 30L, title = "Cat food", description = "", categoryId = 3L)
            coEvery { sectionDao.getSectionById(50L) } returns
                TaskSectionEntity(id = 50L, categoryId = 4L, name = "Sprint")

            assertThat(repository.moveTaskToSection(30L, 50L, 0)).isFalse()
            coVerify(exactly = 0) { taskDao.updateTaskSectionAndRank(any(), any(), any()) }
        }

    @Test
    fun `moveTaskToSection rejects a subtask`() =
        runTest {
            coEvery { taskDao.getTaskById(31L) } returns
                TaskEntity(id = 31L, title = "Sub", description = "", categoryId = 3L, parentTaskId = 30L)

            assertThat(repository.moveTaskToSection(31L, null, 0)).isFalse()
        }

    private fun task(
        id: Long,
        sectionId: Long?,
        rank: String,
    ) = TaskEntity(
        id = id,
        title = "Task $id",
        description = "",
        categoryId = 3L,
        sectionId = sectionId,
        rank = rank,
    )
}
