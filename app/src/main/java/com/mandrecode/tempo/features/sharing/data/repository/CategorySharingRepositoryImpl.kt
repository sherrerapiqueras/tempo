package com.mandrecode.tempo.features.sharing.data.repository

import com.mandrecode.tempo.core.data.entity.SyncedCategoryMembershipEntity
import com.mandrecode.tempo.core.data.entity.SyncedRecordEntity
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAuthenticatedExecutor
import com.mandrecode.tempo.features.sharing.data.remote.CategoryMemberDto
import com.mandrecode.tempo.features.sharing.data.remote.ShareCategoryRequestDto
import com.mandrecode.tempo.features.sharing.data.remote.SharedCategorySummaryDto
import com.mandrecode.tempo.features.sharing.data.remote.SharingApiClient
import com.mandrecode.tempo.features.sharing.data.remote.UpdateMemberRoleRequestDto
import com.mandrecode.tempo.features.sharing.domain.model.CategoryMember
import com.mandrecode.tempo.features.sharing.domain.model.CategoryRole
import com.mandrecode.tempo.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.features.sharing.domain.model.SharedCategorySummary
import com.mandrecode.tempo.features.sharing.domain.model.SharingError
import com.mandrecode.tempo.features.sharing.domain.model.SharingResult
import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.sync.data.diff.CategorySnapshot
import com.mandrecode.tempo.features.sync.data.diff.SyncJson
import com.mandrecode.tempo.features.sync.data.engine.SyncEntityDaos
import com.mandrecode.tempo.features.sync.data.engine.SyncMetaDaos
import com.mandrecode.tempo.features.sync.data.engine.SyncPostCommitEffects
import com.mandrecode.tempo.features.sync.data.engine.SyncRecordApplier
import com.mandrecode.tempo.features.sync.data.engine.SyncSideEffectNotifier
import com.mandrecode.tempo.features.sync.data.engine.SyncTransactionRunner
import com.mandrecode.tempo.features.sync.data.mapper.SyncEntityTypeMapper
import com.mandrecode.tempo.features.sync.domain.repository.SyncScheduler
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.Task
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Room + Ktor implementation of [CategorySharingRepository] (#298).
 *
 * All local Room mutations happen inside [txRunner] transactions; reminder cancellations and
 * on-demand sync requests run strictly after commit.
 */
@Singleton
class CategorySharingRepositoryImpl
    @Inject
    constructor(
        private val apiClient: SharingApiClient,
        private val authenticatedExecutor: CloudAuthenticatedExecutor,
        private val entityDaos: SyncEntityDaos,
        private val metaDaos: SyncMetaDaos,
        private val txRunner: SyncTransactionRunner,
        private val sideEffectNotifier: SyncSideEffectNotifier,
        private val syncScheduler: SyncScheduler,
        private val clock: Clock,
    ) : CategorySharingRepository {
        private val recordApplier = SyncRecordApplier(entityDaos, metaDaos)

        override fun observeCategoryRoles(): Flow<Map<String, CategoryRole>> =
            metaDaos.membershipDao.observeAll().map { rows ->
                rows
                    .mapNotNull { row ->
                        CategoryRole.fromWireName(row.role)?.let { row.categoryUid to it }
                    }.toMap()
            }

        override suspend fun getRoleForCategoryUid(categoryUid: String): CategoryRole? =
            metaDaos.membershipDao
                .getAll()
                .firstOrNull { it.categoryUid == categoryUid }
                ?.let { CategoryRole.fromWireName(it.role) }

        override suspend fun getRoleForCategoryId(categoryId: Long): CategoryRole? {
            val uid = entityDaos.categoryDao.getCategoryById(categoryId)?.uid ?: return null
            return getRoleForCategoryUid(uid)
        }

        override suspend fun shareCategory(category: Category): SharingResult<SharedCategorySummary> =
            if (category.uid == DEFAULT_INBOX_UID) {
                SharingResult.Failure(SharingError.InboxNotShareable)
            } else {
                val request =
                    ShareCategoryRequestDto(
                        name = category.name,
                        color = category.color,
                        icon = category.icon,
                        sectionsEnabled = category.sectionsEnabled,
                        rank = category.rank.takeIf { it.isNotEmpty() },
                        createdAt = category.createdAt.takeIf { it > 0L },
                    )
                when (val result = execute { token -> apiClient.shareCategory(token, category.uid, request) }) {
                    is SharingResult.Success -> {
                        val summary = result.data.toDomain()
                        persistSharedCategoryLocally(
                            entityDaos = entityDaos,
                            metaDaos = metaDaos,
                            txRunner = txRunner,
                            nowMs = clock.now().toEpochMilliseconds(),
                            category = category,
                            summary = summary,
                        )
                        syncScheduler.schedulePeriodicIfActive()
                        syncScheduler.requestImmediateSync()
                        SharingResult.Success(summary)
                    }

                    is SharingResult.Failure -> {
                        result
                    }
                }
            }

        override suspend fun unshareCategory(categoryUid: String): SharingResult<Unit> {
            val result = execute { token -> apiClient.unshareCategory(token, categoryUid) }
            if (result is SharingResult.Success) {
                clearSharingMetadataKeepingLocalRows(entityDaos, metaDaos, txRunner, categoryUid)
            }
            return result
        }

        override suspend fun listMembers(categoryUid: String): SharingResult<List<CategoryMember>> =
            when (val result = execute { token -> apiClient.listMembers(token, categoryUid) }) {
                is SharingResult.Success -> SharingResult.Success(result.data.members.map { it.toDomain() })
                is SharingResult.Failure -> result
            }

        override suspend fun updateMemberRole(
            categoryUid: String,
            accountId: String,
            role: ShareableRole,
        ): SharingResult<CategoryMember> {
            val request = UpdateMemberRoleRequestDto(role = role.name)
            return when (
                val result = execute { token -> apiClient.updateMemberRole(token, categoryUid, accountId, request) }
            ) {
                is SharingResult.Success -> SharingResult.Success(result.data.toDomain())
                is SharingResult.Failure -> result
            }
        }

        override suspend fun removeMember(
            categoryUid: String,
            accountId: String,
        ): SharingResult<Unit> = execute { token -> apiClient.removeMember(token, categoryUid, accountId) }

        override suspend fun leaveCategory(categoryUid: String): SharingResult<Unit> {
            val result = execute { token -> apiClient.leaveCategory(token, categoryUid) }
            if (result is SharingResult.Success) {
                val deletedTasks = mutableListOf<Task>()
                txRunner.runInTransaction {
                    metaDaos.applyGuardDao.enable()
                    try {
                        recordApplier.removeRevokedCategoryLocally(categoryUid, deletedTasks)
                        val remaining = metaDaos.membershipDao.getAll().filterNot { it.categoryUid == categoryUid }
                        metaDaos.membershipDao.replaceAll(remaining)
                    } finally {
                        metaDaos.applyGuardDao.disable()
                    }
                }
                if (deletedTasks.isNotEmpty()) {
                    sideEffectNotifier.onLocalDataChanged(SyncPostCommitEffects(deletedTasks = deletedTasks))
                }
            }
            return result
        }

        private suspend fun <T> execute(block: suspend (accessToken: String) -> SharingResult<T>): SharingResult<T> {
            val cloudResult =
                authenticatedExecutor.executeAuthenticated { token ->
                    when (val inner = block(token)) {
                        is SharingResult.Success -> {
                            CloudResult.Success(inner)
                        }

                        is SharingResult.Failure -> {
                            if (inner.error == SharingError.SessionRevoked) {
                                CloudResult.Failure(CloudError.SessionRevoked)
                            } else {
                                CloudResult.Success(inner)
                            }
                        }
                    }
                }
            return when (cloudResult) {
                is CloudResult.Success -> cloudResult.data
                is CloudResult.Failure -> SharingResult.Failure(cloudResult.error.toSharingError())
            }
        }
    }

private suspend fun persistSharedCategoryLocally(
    entityDaos: SyncEntityDaos,
    metaDaos: SyncMetaDaos,
    txRunner: SyncTransactionRunner,
    nowMs: Long,
    category: Category,
    summary: SharedCategorySummary,
) {
    txRunner.runInTransaction {
        metaDaos.membershipDao.upsertAll(
            listOf(
                SyncedCategoryMembershipEntity(
                    categoryUid = summary.categoryUid,
                    role = summary.role.name,
                    joinedAt = summary.sharedAt.toString(),
                ),
            ),
        )
        val snapshotJson =
            SyncJson.SNAPSHOT.encodeToString(
                CategorySnapshot.serializer(),
                CategorySnapshot(
                    name = summary.name,
                    color = summary.color,
                    icon = summary.icon,
                    sectionsEnabled = category.sectionsEnabled,
                    rank = summary.rank,
                    createdAt = category.createdAt.takeIf { it > 0L } ?: nowMs,
                ),
            )
        metaDaos.syncedRecordDao.upsert(
            SyncedRecordEntity(
                uid = summary.categoryUid,
                entityType = SyncEntityTypeMapper.TABLE_CATEGORIES,
                serverVersion = summary.version,
                lastSyncedSnapshotJson = snapshotJson,
                syncedAt = nowMs,
            ),
        )
        metaDaos.pendingChangeDao.deleteByKeys(SyncEntityTypeMapper.TABLE_CATEGORIES, listOf(summary.categoryUid))
        // Re-save unsynced live sections/tasks outside sync_apply_guard so triggers enqueue pending_changes.
        val localCategory =
            entityDaos.categoryDao.getCategoryByUid(summary.categoryUid) ?: return@runInTransaction
        entityDaos.taskSectionDao.getSectionsByCategorySync(localCategory.id).forEach { section ->
            if (metaDaos.syncedRecordDao.get(section.uid, SyncEntityTypeMapper.TABLE_TASK_SECTIONS) == null) {
                entityDaos.taskSectionDao.updateSection(section)
            }
        }
        entityDaos.taskDao.getTasksByCategoryId(localCategory.id).forEach { task ->
            if (metaDaos.syncedRecordDao.get(task.uid, SyncEntityTypeMapper.TABLE_TASKS) == null) {
                entityDaos.taskDao.updateTask(task)
            }
        }
    }
}

private suspend fun clearSharingMetadataKeepingLocalRows(
    entityDaos: SyncEntityDaos,
    metaDaos: SyncMetaDaos,
    txRunner: SyncTransactionRunner,
    categoryUid: String,
) {
    txRunner.runInTransaction {
        val category = entityDaos.categoryDao.getCategoryByUid(categoryUid)
        if (category != null) {
            val tasks = entityDaos.taskDao.getTasksByCategoryId(category.id)
            tasks
                .map { it.uid }
                .chunked(SQLITE_IN_CLAUSE_CHUNK_SIZE)
                .forEach { chunk ->
                    metaDaos.pendingChangeDao.deleteByKeys(SyncEntityTypeMapper.TABLE_TASKS, chunk)
                }
            tasks.forEach { task ->
                metaDaos.syncedRecordDao.delete(task.uid, SyncEntityTypeMapper.TABLE_TASKS)
            }
            val sections = entityDaos.taskSectionDao.getSectionsByCategorySync(category.id)
            sections
                .map { it.uid }
                .chunked(SQLITE_IN_CLAUSE_CHUNK_SIZE)
                .forEach { chunk ->
                    metaDaos.pendingChangeDao.deleteByKeys(SyncEntityTypeMapper.TABLE_TASK_SECTIONS, chunk)
                }
            sections.forEach { section ->
                metaDaos.syncedRecordDao.delete(section.uid, SyncEntityTypeMapper.TABLE_TASK_SECTIONS)
            }
        }
        metaDaos.pendingChangeDao.deleteByKeys(SyncEntityTypeMapper.TABLE_CATEGORIES, listOf(categoryUid))
        metaDaos.syncedRecordDao.delete(categoryUid, SyncEntityTypeMapper.TABLE_CATEGORIES)
        val remaining = metaDaos.membershipDao.getAll().filterNot { it.categoryUid == categoryUid }
        metaDaos.membershipDao.replaceAll(remaining)
    }
}

private const val SQLITE_IN_CLAUSE_CHUNK_SIZE = 500

private fun SharedCategorySummaryDto.toDomain(): SharedCategorySummary =
    SharedCategorySummary(
        categoryUid = categoryUid,
        name = name,
        color = color,
        icon = icon,
        role = CategoryRole.fromWireName(role) ?: CategoryRole.OWNER,
        version = version,
        rank = rank,
        sharedAt = Instant.parse(sharedAt),
        memberCount = memberCount,
    )

private fun CategoryMemberDto.toDomain(): CategoryMember =
    CategoryMember(
        accountId = accountId,
        role = CategoryRole.fromWireName(role) ?: CategoryRole.VIEWER,
        joinedAt = Instant.parse(joinedAt),
        isCurrent = isCurrent,
    )

private fun CloudError.toSharingError(): SharingError =
    when (this) {
        CloudError.Disabled -> SharingError.Disabled
        CloudError.NotSignedIn -> SharingError.NotSignedIn
        CloudError.SessionRevoked -> SharingError.SessionRevoked
        CloudError.NetworkError -> SharingError.NetworkError
        is CloudError.RateLimited -> SharingError.RateLimited(retryAfterSeconds)
        is CloudError.ServerError -> SharingError.ServerError(statusCode, code, retryable = statusCode >= 500)
        else -> SharingError.NetworkError
    }
