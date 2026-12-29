package com.mandrecode.tempo.features.sync.data.engine

import com.mandrecode.tempo.features.sync.data.mapper.SyncEntityTypeMapper
import com.mandrecode.tempo.features.sync.data.remote.SyncPushItemResultDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushOperationDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushOutcomeDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushResponseDto
import com.mandrecode.tempo.features.tasks.domain.model.Task

/**
 * Applies per-item `POST /v1/sync/push` outcomes inside an active `sync_apply_guard` transaction
 * (#294), preserving concurrent local edits made while a push was in flight and keeping local rows
 * that became private after a shared-to-unshared move.
 */
internal class SyncPushOutcomeApplier(
    private val entityDaos: SyncEntityDaos,
    private val metaDaos: SyncMetaDaos,
    private val recordApplier: SyncRecordApplier,
) {
    suspend fun apply(
        response: SyncPushResponseDto,
        entries: List<PushedJournalEntry>,
        nowMs: Long,
    ): PushApplySummary {
        val entriesByKey =
            entries.associateBy { entry ->
                SyncEntityTypeMapper.fromRoomTable(entry.roomEntityType)?.name to entry.uid
            }
        val acc = PushBatchAccumulator()
        response.results.forEach { result ->
            processPushResultItem(result, entriesByKey[result.entityType to result.uid], nowMs, acc)
        }
        metaDaos.inFlightBatchDao.deleteAll()
        return acc.toSummary()
    }

    private suspend fun processPushResultItem(
        result: SyncPushItemResultDto,
        entry: PushedJournalEntry?,
        nowMs: Long,
        acc: PushBatchAccumulator,
    ) {
        val roomTable = entry?.roomEntityType ?: SyncEntityTypeMapper.toRoomTable(result.entityType)
        when (result.status) {
            SyncPushOutcomeDto.APPLIED,
            SyncPushOutcomeDto.MERGED,
            -> {
                acc.appliedCount++
                if (roomTable != null) {
                    applyAcceptedPushItem(result, roomTable, entry, nowMs, acc)
                }
            }

            SyncPushOutcomeDto.TOMBSTONED -> {
                acc.appliedCount++
                if (roomTable != null) {
                    applyTombstonedPushItem(result, roomTable, entry, nowMs, acc.deletedTasks)
                }
            }

            SyncPushOutcomeDto.REJECTED -> {
                handleRejectedItem(result, roomTable, entry, acc)
            }
        }
    }

    private suspend fun handleRejectedItem(
        result: SyncPushItemResultDto,
        roomTable: String?,
        entry: PushedJournalEntry?,
        acc: PushBatchAccumulator,
    ) {
        val error = result.error
        if (error?.retryable == true) {
            acc.hasRetryable = true
        } else {
            if (acc.permanentCode == null) acc.permanentCode = error?.code
            if (error?.code == CODE_FORBIDDEN || error?.code == CODE_CONFLICT) acc.needsFollowUpPull = true
            if (roomTable != null && entry?.seq != null) {
                metaDaos.pendingChangeDao.acknowledge(result.uid, roomTable, entry.seq)
            }
        }
    }

    private suspend fun applyAcceptedPushItem(
        result: SyncPushItemResultDto,
        roomTable: String,
        entry: PushedJournalEntry?,
        nowMs: Long,
        acc: PushBatchAccumulator,
    ) {
        val record = result.record
        if (record == null || record.deleted) {
            applyTombstonedPushItem(result, roomTable, entry, nowMs, acc.deletedTasks)
            return
        }
        val currentPending = metaDaos.pendingChangeDao.get(result.uid, roomTable)
        val entrySeq = entry?.seq
        val noNewerLocalEdit = currentPending == null || entrySeq == null || currentPending.seq == entrySeq
        if (noNewerLocalEdit) {
            val applied = recordApplier.applyEnvelopes(listOf(record), nowMs)
            acc.upsertedTaskIds += applied.upsertedTaskIds
            acc.deletedTasks += applied.deletedTasks
            if (entrySeq != null) {
                metaDaos.pendingChangeDao.acknowledge(result.uid, roomTable, entrySeq)
            }
        } else {
            // Preserve newer local edit made while the push was in flight.
            recordApplier.upsertSyncedRecordFromEnvelope(record, nowMs)
        }
    }

    private suspend fun applyTombstonedPushItem(
        result: SyncPushItemResultDto,
        roomTable: String,
        entry: PushedJournalEntry?,
        nowMs: Long,
        deletedTasks: MutableList<Task>,
    ) {
        val record = result.record
        val deletedAtMs = record?.deletedAt ?: record?.updatedAt ?: entry?.clientUpdatedAt ?: nowMs
        if (entry?.operation == SyncPushOperationDto.DELETE) {
            // Keep live row if it moved to an unshared category; only drop synced provenance.
            if (!rowExistsLocally(result.uid, roomTable)) {
                recordSyncedTombstone(entityDaos, result.uid, roomTable, deletedAtMs)
            }
            metaDaos.syncedRecordDao.delete(result.uid, roomTable)
            if (entry.seq != null) {
                metaDaos.pendingChangeDao.acknowledge(result.uid, roomTable, entry.seq)
            }
        } else {
            recordApplier.applyTombstone(result.uid, result.entityType, deletedAtMs, deletedTasks)
            // Clear any concurrent local edit queued against the record the server already deleted.
            metaDaos.pendingChangeDao.deleteByKeys(roomTable, listOf(result.uid))
        }
    }

    private suspend fun rowExistsLocally(
        uid: String,
        roomTable: String,
    ): Boolean =
        when (roomTable) {
            SyncEntityTypeMapper.TABLE_CATEGORIES -> entityDaos.categoryDao.getCategoryByUid(uid) != null
            SyncEntityTypeMapper.TABLE_TASK_SECTIONS -> entityDaos.taskSectionDao.getSectionByUid(uid) != null
            SyncEntityTypeMapper.TABLE_TASKS -> entityDaos.taskDao.getTaskByUid(uid) != null
            else -> false
        }

    private companion object {
        const val CODE_FORBIDDEN = "FORBIDDEN"
        const val CODE_CONFLICT = "CONFLICT"
    }
}

private class PushBatchAccumulator {
    var appliedCount: Int = 0
    var hasRetryable: Boolean = false
    var permanentCode: String? = null
    var needsFollowUpPull: Boolean = false
    val upsertedTaskIds: MutableSet<Long> = linkedSetOf()
    val deletedTasks: MutableList<Task> = mutableListOf()

    fun toSummary(): PushApplySummary =
        PushApplySummary(
            effects = SyncPostCommitEffects(upsertedTaskIds, deletedTasks),
            appliedCount = appliedCount,
            hasRetryableItemFailure = hasRetryable,
            permanentErrorCode = permanentCode,
            needsFollowUpPull = needsFollowUpPull,
        )
}
