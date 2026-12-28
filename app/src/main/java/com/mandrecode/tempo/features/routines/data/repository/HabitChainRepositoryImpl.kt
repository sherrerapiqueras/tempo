package com.mandrecode.tempo.features.routines.data.repository

import androidx.room.withTransaction
import com.mandrecode.tempo.core.data.RestoreConflictException
import com.mandrecode.tempo.core.data.entity.HabitChainEntity
import com.mandrecode.tempo.core.data.entity.HabitEntity
import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.core.data.local.dao.HabitChainDao
import com.mandrecode.tempo.core.data.local.dao.HabitChainMemberDao
import com.mandrecode.tempo.core.data.local.dao.HabitDao
import com.mandrecode.tempo.core.data.local.dao.chunkedFlatMap
import com.mandrecode.tempo.core.di.IoDispatcher
import com.mandrecode.tempo.features.routines.data.mapper.toDomain
import com.mandrecode.tempo.features.routines.data.mapper.toEntity
import com.mandrecode.tempo.features.routines.data.mapper.toMemberEntities
import com.mandrecode.tempo.features.routines.domain.model.HabitChain
import com.mandrecode.tempo.features.routines.domain.model.HabitChainDeletionSnapshot
import com.mandrecode.tempo.features.routines.domain.repository.HabitChainRepository
import com.mandrecode.tempo.util.CompletionHistoryUtil
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import javax.inject.Inject

class HabitChainRepositoryImpl
    @Inject
    constructor(
        private val habitChainDao: HabitChainDao,
        private val habitChainMemberDao: HabitChainMemberDao,
        private val habitDao: HabitDao,
        private val database: TempoDatabase,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : HabitChainRepository {
        override fun getAllHabitChains(): Flow<List<HabitChain>> =
            habitChainDao
                .getAllHabitChainsWithMembers()
                .distinctUntilChanged()
                .map { list -> list.toDomain() }
                .distinctUntilChanged()
                .flowOn(ioDispatcher)

        override suspend fun getHabitChainById(id: Long): HabitChain? = habitChainDao.getHabitChainWithMembersById(id)?.toDomain()

        override suspend fun getHabitChainsWithReminders(): List<HabitChain> = habitChainDao.getHabitChainsWithReminders().toDomain()

        override suspend fun insertHabitChain(habitChain: HabitChain): Long =
            database.withTransaction {
                val chainId = habitChainDao.insertHabitChain(habitChain.toEntity())
                val members = habitChain.copy(id = chainId).toMemberEntities()
                if (members.isNotEmpty()) {
                    habitChainMemberDao.insertMembers(members)
                }
                chainId
            }

        override suspend fun updateHabitChain(habitChain: HabitChain) {
            database.withTransaction {
                habitChainDao.updateHabitChain(habitChain.toEntity())
                habitChainMemberDao.deleteByChainId(habitChain.id)
                val members = habitChain.toMemberEntities()
                if (members.isNotEmpty()) {
                    habitChainMemberDao.insertMembers(members)
                }
            }
        }

        override suspend fun deleteHabitChain(habitChain: HabitChain) = habitChainDao.deleteHabitChain(habitChain.toEntity())

        override suspend fun deleteHabitChainWithSnapshot(
            habitChainId: Long,
            deleteHabits: Boolean,
        ): HabitChainDeletionSnapshot =
            database.withTransaction {
                val chain = requireNotNull(habitChainDao.getHabitChainWithMembersById(habitChainId)).toDomain()
                val habits = habitDao.getHabitsByIds(chain.habitIds).toDomain()
                val affectedChainIds =
                    if (chain.habitIds.isEmpty()) {
                        emptyList()
                    } else {
                        habitChainMemberDao.getChainIdsForHabits(chain.habitIds)
                    }
                val affectedChains =
                    if (affectedChainIds.isEmpty()) {
                        listOf(chain)
                    } else {
                        habitChainDao.getHabitChainsWithMembersByIds(affectedChainIds).toDomain()
                    }

                if (deleteHabits) {
                    if (chain.habitIds.isNotEmpty()) {
                        habitDao.deleteHabitsByIds(chain.habitIds)
                    }
                } else if (chain.habitIds.isNotEmpty() && chain.periodicReminder != null) {
                    habitDao.updateHabitsReminder(chain.habitIds, chain.periodicReminder)
                }
                habitChainDao.deleteHabitChain(chain.toEntity())

                HabitChainDeletionSnapshot(
                    chain = chain,
                    habitsBeforeDeletion = habits,
                    affectedChains = affectedChains,
                    deletedHabits = deleteHabits,
                )
            }

        override suspend fun restoreDeletedHabitChain(snapshot: HabitChainDeletionSnapshot) {
            database.withTransaction {
                restoreHabitsForChain(habitDao, snapshot)
                restoreAffectedChains(habitChainDao, habitChainMemberDao, snapshot.affectedChains)
            }
        }

        override suspend fun toggleHabitChainCompletion(
            id: Long,
            isCompleted: Boolean,
            date: LocalDate,
        ) {
            val habitChain = habitChainDao.getHabitChainById(id)
            if (habitChain != null) {
                val updatedHistory =
                    CompletionHistoryUtil.updateCompletionHistoryForDate(
                        habitChain.completionHistory,
                        date,
                        isCompleted,
                    )
                habitChainDao.updateHabitChainCompletionHistory(id, updatedHistory)
            }
        }

        override suspend fun getChainsForHabit(habitId: Long): List<HabitChain> {
            val chainIds = habitChainMemberDao.getChainIdsForHabit(habitId)
            if (chainIds.isEmpty()) return emptyList()
            return habitChainDao.getHabitChainsWithMembersByIds(chainIds).toDomain()
        }

        override suspend fun <R> runInTransaction(block: suspend () -> R): R = database.withTransaction { block() }
    }

private suspend fun restoreHabitsForChain(
    habitDao: HabitDao,
    snapshot: HabitChainDeletionSnapshot,
) {
    if (snapshot.habitsBeforeDeletion.isEmpty()) return
    val habitEntities = snapshot.habitsBeforeDeletion.map { it.toEntity() }
    val existingHabits =
        habitEntities
            .map { it.id }
            .chunkedFlatMap { ids -> habitDao.getHabitsByIds(ids) }
            .associateBy { it.id }
    val habitsToInsert = mutableListOf<HabitEntity>()
    if (snapshot.deletedHabits) {
        habitEntities.forEach { entity ->
            val existing = existingHabits[entity.id]
            when {
                existing == null -> habitsToInsert += entity
                existing != entity -> throw RestoreConflictException("habit ${entity.id}")
            }
        }
    } else {
        snapshot.habitsBeforeDeletion.forEachIndexed { index, habit ->
            if (existingHabits[habit.id] == null) {
                habitsToInsert += habitEntities[index]
            } else {
                habitDao.updateHabitReminder(habit.id, habit.reminderDate)
            }
        }
    }
    if (habitsToInsert.isNotEmpty()) {
        habitDao.insertHabits(habitsToInsert)
    }
}

private suspend fun restoreAffectedChains(
    habitChainDao: HabitChainDao,
    habitChainMemberDao: HabitChainMemberDao,
    chains: List<HabitChain>,
) {
    if (chains.isEmpty()) return
    val chainEntities = chains.map { it.toEntity() }
    val existingChains =
        chainEntities
            .map { it.id }
            .chunkedFlatMap { ids -> habitChainDao.getHabitChainsByIds(ids) }
            .associateBy { it.id }
    val chainsToInsert = mutableListOf<HabitChainEntity>()
    chainEntities.forEach { entity ->
        val existing = existingChains[entity.id]
        when {
            existing == null -> chainsToInsert += entity
            existing != entity -> throw RestoreConflictException("habit chain ${entity.id}")
        }
    }
    if (chainsToInsert.isNotEmpty()) {
        habitChainDao.insertHabitChains(chainsToInsert)
    }
    chains.forEach { chain ->
        habitChainMemberDao.deleteByChainId(chain.id)
        val members = chain.toMemberEntities()
        if (members.isNotEmpty()) {
            habitChainMemberDao.insertMembers(members)
        }
    }
}
