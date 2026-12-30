package com.mandrecode.tempo.backend.features.sharing.domain.repository

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.features.sharing.domain.model.CategoryMember
import com.mandrecode.tempo.backend.features.sharing.domain.model.ClaimOwnerOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.LeaveOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.MemberUpdateResult
import com.mandrecode.tempo.backend.features.sharing.domain.model.RemoveMemberOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.backend.features.sharing.domain.model.UnshareOutcome
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTaskSection
import java.util.UUID
import kotlin.time.Instant

/**
 * Persistence contract for category ownership, membership management, and unshare purges
 * (`V6__add_sharing_membership_functions.sql`).
 */
interface SharingRepository {
    fun claimOwnerIfUnowned(
        scope: AccountTransactionScope,
        categoryUid: UUID,
        joinedAt: Instant,
    ): ClaimOwnerOutcome

    fun insertSharedCategory(
        scope: AccountTransactionScope,
        category: SyncCategory,
    )

    fun findSharedCategory(
        scope: AccountTransactionScope,
        categoryUid: UUID,
    ): SyncCategory?

    fun listMembers(
        scope: AccountTransactionScope,
        categoryUid: UUID,
    ): List<CategoryMember>?

    fun updateMemberRole(
        scope: AccountTransactionScope,
        categoryUid: UUID,
        targetAccountId: UUID,
        newRole: ShareableRole,
    ): MemberUpdateResult

    fun removeMember(
        scope: AccountTransactionScope,
        categoryUid: UUID,
        targetAccountId: UUID,
    ): RemoveMemberOutcome

    fun leaveCategory(
        scope: AccountTransactionScope,
        categoryUid: UUID,
    ): LeaveOutcome

    fun unshareCategory(
        scope: AccountTransactionScope,
        categoryUid: UUID,
    ): UnshareOutcome
}

/**
 * Account-lifecycle persistence contract for shared categories (deletion transfer/purge,
 * merge role reconciliation, and export snapshot reads).
 */
interface SharingLifecycleRepository {
    fun cleanupForDeletingAccount(scope: AccountTransactionScope)

    fun mergeMemberships(
        scope: AccountTransactionScope,
        sourceAccountId: UUID,
        targetAccountId: UUID,
    )

    fun listExportCategories(scope: AccountTransactionScope): List<SyncCategory>

    fun listExportSections(scope: AccountTransactionScope): List<SyncTaskSection>

    fun listExportTasks(scope: AccountTransactionScope): List<SyncTask>
}
