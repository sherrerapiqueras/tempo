package com.mandrecode.tempo.backend.features.sharing.application

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.http.ApiException
import com.mandrecode.tempo.backend.core.http.ConflictException
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.FieldError
import com.mandrecode.tempo.backend.core.http.ForbiddenException
import com.mandrecode.tempo.backend.core.http.NotFoundException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.core.http.ValidationException
import com.mandrecode.tempo.backend.features.accounts.auth.DevicePrincipal
import com.mandrecode.tempo.backend.features.accounts.domain.repository.DeviceRepository
import com.mandrecode.tempo.backend.features.sharing.domain.model.ClaimOwnerOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.LeaveOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.MemberUpdateResult
import com.mandrecode.tempo.backend.features.sharing.domain.model.RemoveMemberOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.ShareCategoryInput
import com.mandrecode.tempo.backend.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.backend.features.sharing.domain.model.SharedCategorySummary
import com.mandrecode.tempo.backend.features.sharing.domain.model.SharingConstants
import com.mandrecode.tempo.backend.features.sharing.domain.model.UnshareOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.repository.SharingRepository
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryMemberDto
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryMemberListResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.ShareCategoryRequestDto
import com.mandrecode.tempo.backend.features.sharing.dto.SharedCategorySummaryDto
import com.mandrecode.tempo.backend.features.sharing.dto.SharingDtoMapper.toDto
import com.mandrecode.tempo.backend.features.sharing.dto.UpdateMemberRoleRequestDto
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import com.mandrecode.tempo.backend.features.sync.domain.model.FieldMeta
import com.mandrecode.tempo.backend.features.sync.domain.model.RowSyncState
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncWriteRepository
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Instant

private val RANK_PATTERN = Regex("^[!-~]+$")
private const val INBOX_NOT_SHAREABLE_DETAIL = "The default Inbox category cannot be shared or synced."
private const val NOT_OWNER_DETAIL = "You do not have permission to share this category."
private const val OWNER_REQUIRED_DETAIL = "Only the category owner can perform this action."
private const val CATEGORY_NOT_FOUND_DETAIL = "Shared category not found."
private const val MEMBER_NOT_FOUND_DETAIL = "Member not found in this shared category."
private const val CATEGORY_TOMBSTONED_DETAIL = "This category has already been deleted."
private const val CANNOT_MODIFY_OWNER_DETAIL = "The owner's role cannot be changed."
private const val CANNOT_REMOVE_OWNER_DETAIL = "The category owner cannot be removed."
private const val OWNER_CANNOT_LEAVE_DETAIL = "Owners cannot leave a shared category; unshare or delete it instead."
private const val SESSION_REVOKED_DETAIL = "Device session is no longer active."

/**
 * Persistence collaborators required by [SharingService].
 */
data class SharingStores(
    val databaseClient: DatabaseClient,
    val devices: DeviceRepository,
    val sharingRepository: SharingRepository,
    val syncWriteRepository: SyncWriteRepository,
)

/**
 * Orchestrates shared-category ownership, unsharing, membership listing, role updates, member
 * removal, and voluntary leave (`#298`), enforcing active caller device checks and server-side
 * authorization inside RLS-scoped transactions.
 */
class SharingService(
    private val stores: SharingStores,
    private val clock: () -> Instant = { Clock.System.now() },
) {
    suspend fun shareCategory(
        principal: DevicePrincipal,
        categoryUid: UUID,
        request: ShareCategoryRequestDto,
    ): SharedCategorySummaryDto {
        if (categoryUid == SyncConstants.INBOX_CATEGORY_UID) {
            throw ApiException(ErrorCode.INBOX_NOT_SHAREABLE, INBOX_NOT_SHAREABLE_DETAIL)
        }
        val input = validateShareRequest(categoryUid, request)
        val now = clock()
        val summary =
            stores.databaseClient.inAccountTransaction(principal.accountId) {
                requireActiveDevice(this, principal.deviceId)
                resolveClaimOutcome(
                    scope = this,
                    actorAccountId = principal.accountId,
                    categoryUid = categoryUid,
                    input = input,
                    now = now,
                    outcome = stores.sharingRepository.claimOwnerIfUnowned(this, categoryUid, now),
                )
            }
        return summary.toDto()
    }

    suspend fun unshareCategory(
        principal: DevicePrincipal,
        categoryUid: UUID,
    ) {
        stores.databaseClient.inAccountTransaction(principal.accountId) {
            requireActiveDevice(this, principal.deviceId)
            when (stores.sharingRepository.unshareCategory(this, categoryUid)) {
                UnshareOutcome.UNSHARED -> Unit
                UnshareOutcome.NOT_FOUND -> throw NotFoundException(CATEGORY_NOT_FOUND_DETAIL)
                UnshareOutcome.FORBIDDEN -> throw ForbiddenException(OWNER_REQUIRED_DETAIL)
            }
        }
    }

    suspend fun listMembers(
        principal: DevicePrincipal,
        categoryUid: UUID,
    ): CategoryMemberListResponseDto {
        val members =
            stores.databaseClient.inAccountTransaction(
                accountId = principal.accountId,
                readOnlySnapshot = true,
            ) {
                requireActiveDevice(this, principal.deviceId)
                stores.sharingRepository.listMembers(this, categoryUid)
                    ?: throw NotFoundException(CATEGORY_NOT_FOUND_DETAIL)
            }
        return CategoryMemberListResponseDto(
            categoryUid = categoryUid.toString(),
            members = members.map { it.toDto(principal.accountId) },
        )
    }

    suspend fun updateMemberRole(
        principal: DevicePrincipal,
        categoryUid: UUID,
        targetAccountId: UUID,
        request: UpdateMemberRoleRequestDto,
    ): CategoryMemberDto {
        val newRole =
            ShareableRole.parse(request.role)
                ?: throw ValidationException(errors = listOf(FieldError("role", "Must be EDITOR or VIEWER.")))
        val updated =
            stores.databaseClient.inAccountTransaction(principal.accountId) {
                requireActiveDevice(this, principal.deviceId)
                val result = stores.sharingRepository.updateMemberRole(this, categoryUid, targetAccountId, newRole)
                if (result is MemberUpdateResult.Updated) {
                    result.member
                } else {
                    throw memberUpdateFailureException(result)
                }
            }
        return updated.toDto(principal.accountId)
    }

    suspend fun removeMember(
        principal: DevicePrincipal,
        categoryUid: UUID,
        targetAccountId: UUID,
    ) {
        stores.databaseClient.inAccountTransaction(principal.accountId) {
            requireActiveDevice(this, principal.deviceId)
            val outcome = stores.sharingRepository.removeMember(this, categoryUid, targetAccountId)
            if (outcome != RemoveMemberOutcome.REMOVED) {
                throw removeMemberFailureException(outcome)
            }
        }
    }

    suspend fun leaveCategory(
        principal: DevicePrincipal,
        categoryUid: UUID,
    ) {
        stores.databaseClient.inAccountTransaction(principal.accountId) {
            requireActiveDevice(this, principal.deviceId)
            when (stores.sharingRepository.leaveCategory(this, categoryUid)) {
                LeaveOutcome.LEFT -> Unit
                LeaveOutcome.NOT_FOUND -> throw NotFoundException(CATEGORY_NOT_FOUND_DETAIL)
                LeaveOutcome.OWNER_CANNOT_LEAVE -> throw ConflictException(OWNER_CANNOT_LEAVE_DETAIL)
            }
        }
    }

    private fun resolveClaimOutcome(
        scope: AccountTransactionScope,
        actorAccountId: UUID,
        categoryUid: UUID,
        input: ShareCategoryInput,
        now: Instant,
        outcome: ClaimOwnerOutcome,
    ): SharedCategorySummary =
        when (outcome) {
            ClaimOwnerOutcome.CLAIMED -> createSharedCategory(scope, actorAccountId, input, now)
            ClaimOwnerOutcome.ALREADY_OWNER -> loadExistingSummary(scope, categoryUid, now)
            else -> throw claimFailureException(outcome)
        }

    private fun createSharedCategory(
        scope: AccountTransactionScope,
        actorAccountId: UUID,
        input: ShareCategoryInput,
        now: Instant,
    ): SharedCategorySummary {
        val nowMs = now.toEpochMilliseconds()
        val createdAtMs = input.createdAtMs ?: nowMs
        val effectiveMs = minOf(createdAtMs, nowMs + SyncConstants.CLOCK_SKEW_TOLERANCE_MS)
        val meta = FieldMeta(version = 1L, effectiveUpdatedAtMs = effectiveMs, actorId = actorAccountId.toString())
        val category =
            SyncCategory(
                uid = input.categoryUid,
                name = input.name,
                color = input.color,
                icon = input.icon,
                sectionsEnabled = input.sectionsEnabled,
                rank = input.rank,
                sync =
                    RowSyncState(
                        version = 1L,
                        createdAtMs = createdAtMs,
                        updatedAtMs = effectiveMs,
                        fieldMeta =
                            mapOf(
                                "name" to meta,
                                "color" to meta,
                                "icon" to meta,
                                "sectionsEnabled" to meta,
                                "rank" to meta,
                            ),
                        change = stores.syncWriteRepository.allocateChangeStamp(scope),
                    ),
            )
        stores.sharingRepository.insertSharedCategory(scope, category)
        return SharedCategorySummary(
            categoryUid = category.uid,
            name = category.name,
            color = category.color,
            icon = category.icon,
            role = CategoryRole.OWNER,
            version = category.sync.version,
            rank = category.rank,
            sharedAt = now,
            memberCount = 1,
        )
    }

    private fun loadExistingSummary(
        scope: AccountTransactionScope,
        categoryUid: UUID,
        fallbackSharedAt: Instant,
    ): SharedCategorySummary {
        val existing =
            stores.sharingRepository.findSharedCategory(scope, categoryUid)
                ?: throw ValidationException(errors = listOf(FieldError("categoryUid", CATEGORY_TOMBSTONED_DETAIL)))
        val members = stores.sharingRepository.listMembers(scope, categoryUid).orEmpty()
        val sharedAt = members.firstOrNull { it.role == CategoryRole.OWNER }?.joinedAt ?: fallbackSharedAt
        return SharedCategorySummary(
            categoryUid = existing.uid,
            name = existing.name,
            color = existing.color,
            icon = existing.icon,
            role = CategoryRole.OWNER,
            version = existing.sync.version,
            rank = existing.rank,
            sharedAt = sharedAt,
            memberCount = maxOf(members.size, 1),
        )
    }

    private fun requireActiveDevice(
        scope: AccountTransactionScope,
        deviceId: UUID,
    ) {
        stores.devices.findById(scope, deviceId) ?: throw UnauthorizedException(SESSION_REVOKED_DETAIL)
    }
}

private fun claimFailureException(outcome: ClaimOwnerOutcome): RuntimeException =
    when (outcome) {
        ClaimOwnerOutcome.INBOX_FORBIDDEN -> {
            ApiException(ErrorCode.INBOX_NOT_SHAREABLE, INBOX_NOT_SHAREABLE_DETAIL)
        }

        ClaimOwnerOutcome.OWNED_BY_OTHER -> {
            ForbiddenException(NOT_OWNER_DETAIL)
        }

        else -> {
            ValidationException(errors = listOf(FieldError("categoryUid", CATEGORY_TOMBSTONED_DETAIL)))
        }
    }

private fun memberUpdateFailureException(result: MemberUpdateResult): RuntimeException =
    when (result) {
        MemberUpdateResult.NotFound -> NotFoundException(CATEGORY_NOT_FOUND_DETAIL)
        MemberUpdateResult.TargetNotFound -> NotFoundException(MEMBER_NOT_FOUND_DETAIL)
        MemberUpdateResult.Forbidden -> ForbiddenException(OWNER_REQUIRED_DETAIL)
        MemberUpdateResult.CannotModifyOwner -> ForbiddenException(CANNOT_MODIFY_OWNER_DETAIL)
        is MemberUpdateResult.Updated -> error("Unexpected Updated result")
    }

private fun removeMemberFailureException(outcome: RemoveMemberOutcome): RuntimeException =
    when (outcome) {
        RemoveMemberOutcome.NOT_FOUND -> NotFoundException(CATEGORY_NOT_FOUND_DETAIL)
        RemoveMemberOutcome.TARGET_NOT_FOUND -> NotFoundException(MEMBER_NOT_FOUND_DETAIL)
        RemoveMemberOutcome.FORBIDDEN -> ForbiddenException(OWNER_REQUIRED_DETAIL)
        RemoveMemberOutcome.CANNOT_REMOVE_OWNER -> ConflictException(CANNOT_REMOVE_OWNER_DETAIL)
        RemoveMemberOutcome.REMOVED -> error("Unexpected REMOVED outcome")
    }

private fun validateShareRequest(
    categoryUid: UUID,
    request: ShareCategoryRequestDto,
): ShareCategoryInput {
    val errors = mutableListOf<FieldError>()
    val trimmedName = request.name.trim()
    if (trimmedName.isEmpty()) {
        errors += FieldError("name", "Must not be blank.")
    } else if (trimmedName.length > SyncConstants.MAX_CATEGORY_NAME_LENGTH) {
        errors += FieldError("name", "Must be at most ${SyncConstants.MAX_CATEGORY_NAME_LENGTH} characters.")
    }
    if (request.color != null && request.color.length > SyncConstants.MAX_COLOR_LENGTH) {
        errors += FieldError("color", "Must be at most ${SyncConstants.MAX_COLOR_LENGTH} characters.")
    }
    if (request.icon != null && request.icon.length > SyncConstants.MAX_ICON_LENGTH) {
        errors += FieldError("icon", "Must be at most ${SyncConstants.MAX_ICON_LENGTH} characters.")
    }
    val rank = request.rank ?: SharingConstants.DEFAULT_CATEGORY_RANK
    if (rank.isEmpty() || rank.length > SyncConstants.MAX_RANK_LENGTH || !RANK_PATTERN.matches(rank)) {
        errors += FieldError("rank", "Must be 1..${SyncConstants.MAX_RANK_LENGTH} printable ASCII characters.")
    }
    if (errors.isNotEmpty()) {
        throw ValidationException(errors)
    }
    return ShareCategoryInput(
        categoryUid = categoryUid,
        name = trimmedName,
        color = request.color,
        icon = request.icon,
        sectionsEnabled = request.sectionsEnabled,
        rank = rank,
        createdAtMs = request.createdAt,
    )
}
