package com.mandrecode.tempo.backend.features.sync.domain.repository

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryMembership
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import com.mandrecode.tempo.backend.features.sync.domain.model.ChangeStamp
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncEntityType
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPullPage
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPullQuery
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPurgeWatermark
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTaskSection
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTombstone
import java.util.UUID
import kotlin.time.Instant

interface CategoryMembershipRepository {
    fun listForAccount(scope: AccountTransactionScope): List<CategoryMembership>

    fun findRole(
        scope: AccountTransactionScope,
        categoryUid: UUID,
    ): CategoryRole?

    fun upsertMembership(
        scope: AccountTransactionScope,
        categoryUid: UUID,
        role: CategoryRole,
        joinedAt: Instant,
    ): CategoryMembership
}

data class CachedPushResult(
    val requestHash: String,
    val responseJson: String,
    val expiresAt: Instant,
)

data class StorePushResultCommand(
    val idempotencyKey: UUID,
    val requestHash: String,
    val responseJson: String,
    val createdAt: Instant,
    val expiresAt: Instant,
)

interface SyncIdempotencyRepository {
    fun acquireLock(
        scope: AccountTransactionScope,
        idempotencyKey: UUID,
    )

    fun findActive(
        scope: AccountTransactionScope,
        idempotencyKey: UUID,
        now: Instant,
    ): CachedPushResult?

    fun store(
        scope: AccountTransactionScope,
        command: StorePushResultCommand,
    )
}

data class ScopeRemovalCommand(
    val sourceCategoryUid: UUID,
    val destinationCategoryUid: UUID,
    val uid: UUID,
    val version: Long,
    val removedAtMs: Long,
    val change: ChangeStamp,
)

interface SyncQueryRepository {
    fun readPurgeWatermark(scope: AccountTransactionScope): SyncPurgeWatermark

    fun lockCategoriesForUpdate(
        scope: AccountTransactionScope,
        categoryUids: Collection<UUID>,
    )

    fun pullPage(
        scope: AccountTransactionScope,
        query: SyncPullQuery,
    ): SyncPullPage

    fun findTombstone(
        scope: AccountTransactionScope,
        uid: UUID,
        entityType: SyncEntityType,
    ): SyncTombstone?

    fun findCategory(
        scope: AccountTransactionScope,
        uid: UUID,
    ): SyncCategory?

    fun findSection(
        scope: AccountTransactionScope,
        uid: UUID,
    ): SyncTaskSection?

    fun findTask(
        scope: AccountTransactionScope,
        uid: UUID,
    ): SyncTask?

    fun hasTaskCycle(
        scope: AccountTransactionScope,
        taskUid: UUID,
        proposedParentUid: UUID,
    ): Boolean
}

interface SyncWriteRepository {
    fun allocateChangeStamp(scope: AccountTransactionScope): ChangeStamp

    fun upsertCategory(
        scope: AccountTransactionScope,
        category: SyncCategory,
    )

    fun upsertSection(
        scope: AccountTransactionScope,
        section: SyncTaskSection,
        isNew: Boolean,
    )

    fun upsertTask(
        scope: AccountTransactionScope,
        task: SyncTask,
        isNew: Boolean,
    )

    fun recordTaskMoveScopeRemoval(
        scope: AccountTransactionScope,
        command: ScopeRemovalCommand,
    )

    fun recordOrphanTaskTombstone(
        scope: AccountTransactionScope,
        uid: UUID,
        categoryUid: UUID,
        deletedAtMs: Long,
        now: Instant,
    ): SyncTombstone

    fun deleteSectionAndUnsectionTasks(
        scope: AccountTransactionScope,
        section: SyncTaskSection,
        deletedAtMs: Long,
        now: Instant,
    ): SyncTombstone

    fun deleteTaskWithCascade(
        scope: AccountTransactionScope,
        task: SyncTask,
        deletedAtMs: Long,
        now: Instant,
    ): SyncTombstone

    fun deleteCategoryWithCascade(
        scope: AccountTransactionScope,
        category: SyncCategory,
        deletedAtMs: Long,
        now: Instant,
    ): SyncTombstone
}
