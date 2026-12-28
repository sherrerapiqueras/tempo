package com.mandrecode.tempo.features.routines.data.repository

import androidx.room.withTransaction
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.HabitChainEntity
import com.mandrecode.tempo.core.data.entity.HabitChainMemberEntity
import com.mandrecode.tempo.core.data.entity.HabitChainWithMembers
import com.mandrecode.tempo.core.data.entity.HabitEntity
import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.core.data.local.dao.HabitChainDao
import com.mandrecode.tempo.core.data.local.dao.HabitChainMemberDao
import com.mandrecode.tempo.core.data.local.dao.HabitDao
import com.mandrecode.tempo.features.routines.domain.model.Habit
import com.mandrecode.tempo.features.routines.domain.model.HabitChain
import com.mandrecode.tempo.features.routines.domain.model.HabitChainDeletionSnapshot
import com.mandrecode.tempo.features.routines.domain.repository.HabitChainRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.After
import org.junit.Before
import org.junit.Test

class HabitChainRepositoryTest {
    private lateinit var habitChainDao: HabitChainDao
    private lateinit var habitChainMemberDao: HabitChainMemberDao
    private lateinit var database: TempoDatabase
    private lateinit var habitDao: HabitDao
    private lateinit var repository: HabitChainRepository

    private val fixedDate = LocalDateTime(2024, 1, 1, 12, 0, 0)

    private val testChainEntity =
        HabitChainEntity(
            id = 1,
            title = "Morning Routine",
            completionHistory = "",
            createdDate = fixedDate,
        )

    private val testChainMembers =
        listOf(
            HabitChainMemberEntity(chainId = 1, habitId = 1, sortOrder = 0),
            HabitChainMemberEntity(chainId = 1, habitId = 2, sortOrder = 1),
            HabitChainMemberEntity(chainId = 1, habitId = 3, sortOrder = 2),
        )

    private val testChainWithMembers =
        HabitChainWithMembers(
            chain = testChainEntity,
            members = testChainMembers,
        )

    private val testChain =
        HabitChain(
            id = 1,
            title = "Morning Routine",
            habitIds = listOf(1L, 2L, 3L),
            completionHistory = "",
            createdDate = fixedDate,
        )

    @Before
    fun setUp() {
        habitChainDao = mockk(relaxed = true)
        habitChainMemberDao = mockk(relaxed = true)
        database = mockk(relaxed = true)
        habitDao = mockk(relaxed = true)

        mockkStatic("androidx.room.RoomDatabaseKt")
        @Suppress("UNCHECKED_CAST")
        coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
            (args[1] as (suspend () -> Any?)).invoke()
        }

        repository =
            HabitChainRepositoryImpl(
                habitChainDao,
                habitChainMemberDao,
                habitDao,
                database,
                Dispatchers.Unconfined,
            )
    }

    @After
    fun tearDown() {
        unmockkStatic("androidx.room.RoomDatabaseKt")
    }

    @Test
    fun `getAllHabitChains delegates to dao`() =
        runTest {
            every { habitChainDao.getAllHabitChainsWithMembers() } returns flowOf(listOf(testChainWithMembers))

            val result = repository.getAllHabitChains().first()
            assertThat(result).containsExactly(testChain)
        }

    @Test
    fun `getHabitChainById delegates to dao`() =
        runTest {
            coEvery { habitChainDao.getHabitChainWithMembersById(1) } returns testChainWithMembers

            val result = repository.getHabitChainById(1)
            assertThat(result).isEqualTo(testChain)
        }

    @Test
    fun `insertHabitChain delegates to dao inside a transaction and returns id`() =
        runTest {
            coEvery { habitChainDao.insertHabitChain(any()) } returns 1L

            val result = repository.insertHabitChain(testChain)
            assertThat(result).isEqualTo(1L)
            coVerify { database.withTransaction(any<suspend () -> Any?>()) }
            coVerify { habitChainMemberDao.insertMembers(any()) }
        }

    @Test
    fun `updateHabitChain delegates to dao`() =
        runTest {
            repository.updateHabitChain(testChain)
            coVerify { habitChainDao.updateHabitChain(any()) }
            coVerify { habitChainMemberDao.deleteByChainId(testChain.id) }
            coVerify { habitChainMemberDao.insertMembers(any()) }
        }

    @Test
    fun `deleteHabitChain delegates to dao`() =
        runTest {
            repository.deleteHabitChain(testChain)
            coVerify { habitChainDao.deleteHabitChain(any()) }
        }

    @Test
    fun `toggleHabitChainCompletion updates history when chain exists`() =
        runTest {
            val date = LocalDate(2024, 6, 15)
            coEvery { habitChainDao.getHabitChainById(1) } returns testChainEntity

            repository.toggleHabitChainCompletion(1, true, date)

            coVerify {
                habitChainDao.updateHabitChainCompletionHistory(1, any())
            }
        }

    @Test
    fun `toggleHabitChainCompletion does nothing when chain not found`() =
        runTest {
            val date = LocalDate(2024, 6, 15)
            coEvery { habitChainDao.getHabitChainById(999) } returns null

            repository.toggleHabitChainCompletion(999, true, date)

            coVerify(exactly = 0) {
                habitChainDao.updateHabitChainCompletionHistory(any(), any())
            }
        }

    @Test
    fun `getHabitChainsWithReminders delegates to dao`() =
        runTest {
            coEvery { habitChainDao.getHabitChainsWithReminders() } returns listOf(testChainWithMembers)

            val result = repository.getHabitChainsWithReminders()
            assertThat(result).containsExactly(testChain)
        }

    @Test
    fun `getChainsForHabit returns chains containing the habit`() =
        runTest {
            coEvery { habitChainMemberDao.getChainIdsForHabit(1L) } returns listOf(1L)
            coEvery { habitChainDao.getHabitChainsWithMembersByIds(listOf(1L)) } returns listOf(testChainWithMembers)

            val result = repository.getChainsForHabit(1L)
            assertThat(result).containsExactly(testChain)
        }

    @Test
    fun `getChainsForHabit returns empty list when habit is not in any chain`() =
        runTest {
            coEvery { habitChainMemberDao.getChainIdsForHabit(999L) } returns emptyList()

            val result = repository.getChainsForHabit(999L)
            assertThat(result).isEmpty()
        }

    @Test
    fun `getChainsForHabit fetches multiple chains in single query`() =
        runTest {
            val secondChainEntity =
                HabitChainEntity(
                    id = 2,
                    title = "Evening Routine",
                    completionHistory = "",
                    createdDate = fixedDate,
                )
            val secondChainWithMembers =
                HabitChainWithMembers(
                    chain = secondChainEntity,
                    members = listOf(HabitChainMemberEntity(chainId = 2, habitId = 1, sortOrder = 0)),
                )

            coEvery { habitChainMemberDao.getChainIdsForHabit(1L) } returns listOf(1L, 2L)
            coEvery { habitChainDao.getHabitChainsWithMembersByIds(listOf(1L, 2L)) } returns
                listOf(testChainWithMembers, secondChainWithMembers)

            val result = repository.getChainsForHabit(1L)
            assertThat(result).hasSize(2)
            coVerify(exactly = 1) { habitChainDao.getHabitChainsWithMembersByIds(any()) }
        }

    @Test
    fun `deleteHabitChainWithSnapshot fetches affected chains in one membership query`() =
        runTest {
            coEvery { habitChainDao.getHabitChainWithMembersById(testChain.id) } returns testChainWithMembers
            coEvery { habitDao.getHabitsByIds(testChain.habitIds) } returns emptyList()
            coEvery { habitChainMemberDao.getChainIdsForHabits(testChain.habitIds) } returns listOf(testChain.id)
            coEvery { habitChainDao.getHabitChainsWithMembersByIds(listOf(testChain.id)) } returns
                listOf(testChainWithMembers)

            val snapshot = repository.deleteHabitChainWithSnapshot(testChain.id, deleteHabits = false)

            assertThat(snapshot.affectedChains).containsExactly(testChain)
            coVerify(exactly = 1) { habitChainMemberDao.getChainIdsForHabits(testChain.habitIds) }
            coVerify(exactly = 0) { habitChainMemberDao.getChainIdsForHabit(any()) }
        }

    @Test
    fun `restoreDeletedHabitChain rejects a reused chain id`() =
        runTest {
            coEvery { habitChainDao.getHabitChainsByIds(listOf(testChain.id)) } returns
                listOf(HabitChainEntity(id = testChain.id, title = "Unrelated", createdDate = fixedDate))
            val snapshot =
                HabitChainDeletionSnapshot(
                    chain = testChain,
                    habitsBeforeDeletion = emptyList(),
                    affectedChains = listOf(testChain),
                    deletedHabits = true,
                )

            val result = runCatching { repository.restoreDeletedHabitChain(snapshot) }

            assertThat(result.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
            coVerify(exactly = 0) { habitChainDao.updateHabitChain(any()) }
            coVerify(exactly = 0) { habitChainMemberDao.deleteByChainId(any()) }
        }

    @Test
    fun `restoreDeletedHabitChain rejects a reused deleted habit id`() =
        runTest {
            val habit = Habit(id = 1L, title = "Deleted", description = "", createdDate = fixedDate)
            coEvery { habitDao.getHabitsByIds(listOf(habit.id)) } returns
                listOf(HabitEntity(id = habit.id, title = "Unrelated", description = "", createdDate = fixedDate))
            val snapshot =
                HabitChainDeletionSnapshot(
                    chain = testChain,
                    habitsBeforeDeletion = listOf(habit),
                    affectedChains = listOf(testChain),
                    deletedHabits = true,
                )

            val result = runCatching { repository.restoreDeletedHabitChain(snapshot) }

            assertThat(result.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
            coVerify(exactly = 0) { habitDao.updateHabit(any()) }
            coVerify(exactly = 0) { habitChainDao.insertHabitChain(any()) }
        }

    @Test
    fun `restoreDeletedHabitChain only restores reminder for preserved habit`() =
        runTest {
            val originalReminder = LocalDateTime(2026, 7, 20, 9, 0)
            val habit =
                Habit(
                    id = 1L,
                    title = "Original",
                    description = "",
                    reminderDate = originalReminder,
                    createdDate = fixedDate,
                )
            coEvery { habitDao.getHabitsByIds(listOf(habit.id)) } returns
                listOf(
                    HabitEntity(
                        id = habit.id,
                        title = "Edited during undo window",
                        description = "",
                        reminderDate = testChain.periodicReminder,
                        createdDate = fixedDate,
                    ),
                )
            val snapshot =
                HabitChainDeletionSnapshot(
                    chain = testChain,
                    habitsBeforeDeletion = listOf(habit),
                    affectedChains = emptyList(),
                    deletedHabits = false,
                )

            repository.restoreDeletedHabitChain(snapshot)

            coVerify { habitDao.updateHabitReminder(habit.id, originalReminder) }
            coVerify(exactly = 0) { habitDao.updateHabit(any()) }
        }

    @Test
    fun `restoreDeletedHabitChain inserts missing preserved habits and matching chains`() =
        runTest {
            val habit = Habit(id = 1L, title = "Missing", description = "", createdDate = fixedDate)
            val chain = testChain.copy(habitIds = emptyList())
            coEvery { habitDao.getHabitsByIds(listOf(1L)) } returns emptyList()
            coEvery { habitChainDao.getHabitChainsByIds(listOf(chain.id)) } returns
                listOf(testChainEntity)
            val snapshot =
                HabitChainDeletionSnapshot(
                    chain = chain,
                    habitsBeforeDeletion = listOf(habit),
                    affectedChains = listOf(chain),
                    deletedHabits = false,
                )

            repository.restoreDeletedHabitChain(snapshot)

            coVerify { habitDao.insertHabits(match { it.single().id == 1L }) }
            coVerify(exactly = 0) { habitChainDao.insertHabitChains(any()) }
            coVerify(exactly = 0) { habitChainMemberDao.insertMembers(any()) }
        }
}
