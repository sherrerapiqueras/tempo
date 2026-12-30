package com.mandrecode.tempo.features.sync.data.engine

import com.mandrecode.tempo.core.data.entity.SyncFullResyncStagingEntity
import com.mandrecode.tempo.core.data.entity.SyncStateEntity
import com.mandrecode.tempo.core.data.entity.SyncedCategoryMembershipEntity
import com.mandrecode.tempo.core.data.entity.SyncedRecordEntity
import com.mandrecode.tempo.features.sync.data.diff.SyncJson
import com.mandrecode.tempo.features.sync.data.diff.TaskSectionSnapshot
import com.mandrecode.tempo.features.sync.data.diff.TaskSnapshot
import com.mandrecode.tempo.features.sync.data.mapper.SyncEntityTypeMapper
import com.mandrecode.tempo.features.sync.data.remote.CategoryMembershipSummaryDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPullResponseDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushResponseDto
import com.mandrecode.tempo.features.sync.data.remote.SyncRecordEnvelopeDto
import com.mandrecode.tempo.features.sync.domain.model.SyncEntityType
import com.mandrecode.tempo.features.tasks.domain.model.Task
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject
import javax.inject.Singleton

/** Outcome of atomically applying a push batch response inside Room. */
data class PushApplySummary(
    val effects: SyncPostCommitEffects = SyncPostCommitEffects(),
    val appliedCount: Int = 0,
    val hasRetryableItemFailure: Boolean = false,
    val permanentErrorCode: String? = null,
    val needsFollowUpPull: Boolean = false,
)

/**
 * Coordinates atomic Room transactions for delta pulls, staged full resyncs, push outcomes,
 * journal retirement, membership-loss cleanup, and account-reset cleanup (#294).
 */
@Singleton
class SyncLocalApplier
    @Inject
    constructor(
        private val entityDaos: SyncEntityDaos,
        private val metaDaos: SyncMetaDaos,
        private val txRunner: SyncTransactionRunner,
    ) {
        private val recordApplier = SyncRecordApplier(entityDaos, metaDaos)
        private val pushOutcomeApplier = SyncPushOutcomeApplier(entityDaos, metaDaos, recordApplier)

        suspend fun loadPushPlanningState(): PushPlanningState =
            txRunner.runInTransaction {
                PushPlanningState(
                    pendingChanges = metaDaos.pendingChangeDao.getAll(),
                    memberships = metaDaos.membershipDao.getAll(),
                    syncedRecords = metaDaos.syncedRecordDao.getAll(),
                    tombstones = entityDaos.tombstoneDao.getAll(),
                    categories = entityDaos.categoryDao.getAllCategoriesSync(),
                    sections = entityDaos.taskSectionDao.getAllSectionsSync(),
                    tasks = entityDaos.taskDao.getAllTasksSync(),
                )
            }

        suspend fun acknowledgeSkipped(entries: List<SkippedJournalEntry>) {
            if (entries.isEmpty()) return
            txRunner.runInTransaction {
                entries.forEach { skipped ->
                    metaDaos.pendingChangeDao.acknowledge(skipped.uid, skipped.entityType, skipped.seq)
                }
            }
        }

        suspend fun applyPullPage(
            accountId: String,
            response: SyncPullResponseDto,
            nowMs: Long,
        ): SyncPostCommitEffects =
            txRunner.runInTransaction {
                withApplyGuard {
                    val roleOverrides =
                        if (!response.hasMore) {
                            response.memberships.associate { it.categoryUid to it.role }
                        } else {
                            emptyMap()
                        }
                    val effects = recordApplier.applyEnvelopes(response.changes, nowMs, roleOverrides)
                    val deletedTasks = effects.deletedTasks.toMutableList()
                    val currentState = metaDaos.syncStateDao.get() ?: SyncStateEntity(accountId = accountId)
                    if (!response.hasMore) {
                        handleMembershipChanges(response.memberships, deletedTasks)
                        metaDaos.syncStateDao.upsert(
                            currentState.copy(
                                accountId = accountId,
                                completedCursor = response.cursor,
                                pendingPullCursor = null,
                                pendingPullIsFullResync = false,
                            ),
                        )
                    } else {
                        metaDaos.syncStateDao.upsert(
                            currentState.copy(
                                accountId = accountId,
                                pendingPullCursor = response.cursor,
                                pendingPullIsFullResync = false,
                            ),
                        )
                    }
                    SyncPostCommitEffects(effects.upsertedTaskIds, deletedTasks)
                }
            }

        suspend fun stageFullResyncPage(
            accountId: String,
            response: SyncPullResponseDto,
        ) {
            txRunner.runInTransaction {
                val staged =
                    response.changes.mapNotNull { env ->
                        if (SyncEntityType.fromWireName(env.entityType)?.isSupportedInV2 != true) {
                            null
                        } else {
                            SyncFullResyncStagingEntity(
                                uid = env.uid,
                                entityType = env.entityType,
                                version = env.version,
                                deleted = env.deleted,
                                deletedAt = env.deletedAt,
                                updatedAt = env.updatedAt,
                                payloadJson = env.payload?.toString(),
                            )
                        }
                    }
                if (staged.isNotEmpty()) {
                    metaDaos.stagingDao.upsertAll(staged)
                }
                val currentState = metaDaos.syncStateDao.get() ?: SyncStateEntity(accountId = accountId)
                metaDaos.syncStateDao.upsert(
                    currentState.copy(
                        accountId = accountId,
                        pendingPullCursor = response.cursor,
                        pendingPullIsFullResync = true,
                    ),
                )
            }
        }

        suspend fun commitFullResync(
            accountId: String,
            finalCursor: String,
            memberships: List<CategoryMembershipSummaryDto>,
            nowMs: Long,
        ): SyncPostCommitEffects =
            txRunner.runInTransaction {
                withApplyGuard {
                    val envelopes = metaDaos.stagingDao.getAll().map { it.toEnvelopeDto() }
                    val existingSynced = metaDaos.syncedRecordDao.getAll()
                    val activeUids = memberships.map { it.categoryUid }.toSet()
                    val lostUids =
                        metaDaos.membershipDao
                            .getAll()
                            .map { it.categoryUid }
                            .toSet() - activeUids
                    val stagedAllKeys =
                        envelopes
                            .mapNotNull { env ->
                                SyncEntityTypeMapper.toRoomTable(env.entityType)?.let { env.uid to it }
                            }.toSet()

                    val roleOverrides = memberships.associate { it.categoryUid to it.role }
                    val applyEffects = recordApplier.applyEnvelopes(envelopes, nowMs, roleOverrides)
                    stagedAllKeys
                        .groupBy({ it.second }, { it.first })
                        .forEach { (table, uids) ->
                            uids.chunked(SQLITE_IN_CLAUSE_CHUNK_SIZE).forEach { chunk ->
                                metaDaos.pendingChangeDao.deleteByKeys(table, chunk)
                            }
                        }
                    val deletedTasks = applyEffects.deletedTasks.toMutableList()
                    pruneAbsentSyncedRows(existingSynced, stagedAllKeys, activeUids, lostUids, nowMs, deletedTasks)
                    handleMembershipChanges(memberships, deletedTasks)
                    metaDaos.stagingDao.deleteAll()

                    val currentState = metaDaos.syncStateDao.get() ?: SyncStateEntity(accountId = accountId)
                    metaDaos.syncStateDao.upsert(
                        currentState.copy(
                            accountId = accountId,
                            completedCursor = finalCursor,
                            pendingPullCursor = null,
                            pendingPullIsFullResync = false,
                        ),
                    )
                    SyncPostCommitEffects(applyEffects.upsertedTaskIds, deletedTasks)
                }
            }

        suspend fun applyPushResponse(
            response: SyncPushResponseDto,
            entries: List<PushedJournalEntry>,
            nowMs: Long,
        ): PushApplySummary =
            txRunner.runInTransaction {
                withApplyGuard {
                    pushOutcomeApplier.apply(response, entries, nowMs)
                }
            }

        suspend fun clearSyncState() {
            txRunner.runInTransaction {
                metaDaos.syncStateDao.deleteAll()
                metaDaos.membershipDao.deleteAll()
                metaDaos.inFlightBatchDao.deleteAll()
                metaDaos.stagingDao.deleteAll()
                metaDaos.syncedRecordDao.deleteAll()
                entityDaos.tombstoneDao.clearAllSyncedAt()
            }
        }

        private suspend fun handleMembershipChanges(
            newMemberships: List<CategoryMembershipSummaryDto>,
            deletedTasks: MutableList<Task>,
        ) {
            val previous = metaDaos.membershipDao.getAll()
            val lostUids = previous.map { it.categoryUid }.toSet() - newMemberships.map { it.categoryUid }.toSet()
            if (lostUids.isNotEmpty()) {
                lostUids.forEach { lostUid ->
                    recordApplier.removeRevokedCategoryLocally(lostUid, deletedTasks)
                }
                metaDaos.syncedRecordDao
                    .getAll()
                    .filter { snapshotCategoryUid(it) in lostUids }
                    .forEach { metaDaos.syncedRecordDao.delete(it.uid, it.entityType) }
            }
            metaDaos.membershipDao.replaceAll(
                newMemberships.map { dto ->
                    SyncedCategoryMembershipEntity(dto.categoryUid, dto.role, dto.joinedAt)
                },
            )
        }

        private suspend fun pruneAbsentSyncedRows(
            existingSynced: List<SyncedRecordEntity>,
            stagedAllKeys: Set<Pair<String, String>>,
            activeMembershipUids: Set<String>,
            lostCategoryUids: Set<String>,
            nowMs: Long,
            deletedTasks: MutableList<Task>,
        ) {
            existingSynced
                .filter { (it.uid to it.entityType) !in stagedAllKeys }
                .filter { record ->
                    val categoryUid = snapshotCategoryUid(record)
                    val inLost = categoryUid != null && categoryUid in lostCategoryUids
                    val inActiveOrUnknown = categoryUid == null || categoryUid in activeMembershipUids
                    !inLost && inActiveOrUnknown
                }.forEach { record ->
                    SyncEntityTypeMapper.fromRoomTable(record.entityType)?.let { type ->
                        // Skip rows already removed by a staged parent/category cascade to keep its deletedAt.
                        if (metaDaos.syncedRecordDao.get(record.uid, record.entityType) != null) {
                            recordApplier.applyTombstone(record.uid, type.name, nowMs, deletedTasks)
                        }
                        metaDaos.pendingChangeDao.deleteByKeys(record.entityType, listOf(record.uid))
                    }
                }
        }

        private suspend fun <R> withApplyGuard(block: suspend () -> R): R {
            metaDaos.applyGuardDao.enable()
            return try {
                block()
            } finally {
                metaDaos.applyGuardDao.disable()
            }
        }
    }

private const val SQLITE_IN_CLAUSE_CHUNK_SIZE = 500

private fun SyncFullResyncStagingEntity.toEnvelopeDto(): SyncRecordEnvelopeDto {
    val payload =
        payloadJson?.let { raw ->
            try {
                SyncJson.SNAPSHOT.decodeFromString(JsonObject.serializer(), raw)
            } catch (_: SerializationException) {
                null
            }
        }
    return SyncRecordEnvelopeDto(uid, entityType, version, deleted, deletedAt, updatedAt, payload)
}

private fun snapshotCategoryUid(record: SyncedRecordEntity): String? =
    when (record.entityType) {
        SyncEntityTypeMapper.TABLE_CATEGORIES -> record.uid
        SyncEntityTypeMapper.TABLE_TASK_SECTIONS -> decodeSectionCategoryUid(record.lastSyncedSnapshotJson)
        SyncEntityTypeMapper.TABLE_TASKS -> decodeTaskCategoryUid(record.lastSyncedSnapshotJson)
        else -> null
    }

private fun decodeSectionCategoryUid(rawJson: String): String? =
    try {
        SyncJson.SNAPSHOT.decodeFromString(TaskSectionSnapshot.serializer(), rawJson).categoryUid
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

private fun decodeTaskCategoryUid(rawJson: String): String? =
    try {
        SyncJson.SNAPSHOT.decodeFromString(TaskSnapshot.serializer(), rawJson).categoryUid
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
