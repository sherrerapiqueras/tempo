package com.mandrecode.tempo.features.sync.data.engine

import com.mandrecode.tempo.core.data.local.dao.CategoryDao
import com.mandrecode.tempo.core.data.local.dao.PendingChangeDao
import com.mandrecode.tempo.core.data.local.dao.SyncApplyGuardDao
import com.mandrecode.tempo.core.data.local.dao.SyncFullResyncStagingDao
import com.mandrecode.tempo.core.data.local.dao.SyncInFlightBatchDao
import com.mandrecode.tempo.core.data.local.dao.SyncStateDao
import com.mandrecode.tempo.core.data.local.dao.SyncedCategoryMembershipDao
import com.mandrecode.tempo.core.data.local.dao.SyncedRecordDao
import com.mandrecode.tempo.core.data.local.dao.TaskDao
import com.mandrecode.tempo.core.data.local.dao.TaskSectionDao
import com.mandrecode.tempo.core.data.local.dao.TombstoneDao
import com.mandrecode.tempo.features.tasks.domain.model.Task
import javax.inject.Inject

/** Grouped Room entity DAOs used by the sync engine (keeps constructor parameter counts small). */
class SyncEntityDaos
    @Inject
    constructor(
        val categoryDao: CategoryDao,
        val taskSectionDao: TaskSectionDao,
        val taskDao: TaskDao,
        val tombstoneDao: TombstoneDao,
    )

/** Grouped Room sync-metadata DAOs used by the sync engine. */
class SyncMetaDaos
    @Inject
    constructor(
        val syncStateDao: SyncStateDao,
        val membershipDao: SyncedCategoryMembershipDao,
        val syncedRecordDao: SyncedRecordDao,
        val pendingChangeDao: PendingChangeDao,
        val inFlightBatchDao: SyncInFlightBatchDao,
        val stagingDao: SyncFullResyncStagingDao,
        val applyGuardDao: SyncApplyGuardDao,
    )

/** Executes sync-apply work inside a single Room write transaction. */
interface SyncTransactionRunner {
    suspend fun <R> runInTransaction(block: suspend () -> R): R
}

/** Task IDs and deleted task snapshots collected inside a transaction for post-commit side effects. */
data class SyncPostCommitEffects(
    val upsertedTaskIds: Set<Long> = emptySet(),
    val deletedTasks: List<Task> = emptyList(),
) {
    val isEmpty: Boolean
        get() = upsertedTaskIds.isEmpty() && deletedTasks.isEmpty()

    operator fun plus(other: SyncPostCommitEffects): SyncPostCommitEffects =
        SyncPostCommitEffects(
            upsertedTaskIds = upsertedTaskIds + other.upsertedTaskIds,
            deletedTasks = deletedTasks + other.deletedTasks,
        )
}

/** Executes reminder/widget updates strictly after a sync Room transaction commits. */
interface SyncSideEffectNotifier {
    suspend fun onLocalDataChanged(effects: SyncPostCommitEffects)
}
