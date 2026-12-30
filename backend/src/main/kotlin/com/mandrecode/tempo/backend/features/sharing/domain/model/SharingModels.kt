package com.mandrecode.tempo.backend.features.sharing.domain.model

import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import java.util.UUID
import kotlin.time.Instant

/**
 * Non-owner roles assignable when inviting or updating a shared category member.
 */
enum class ShareableRole {
    EDITOR,
    VIEWER,
    ;

    fun toCategoryRole(): CategoryRole =
        when (this) {
            EDITOR -> CategoryRole.EDITOR
            VIEWER -> CategoryRole.VIEWER
        }

    companion object {
        fun parse(raw: String): ShareableRole? = entries.firstOrNull { it.name == raw }
    }
}

/**
 * Validated request data for enabling sharing on a category.
 */
data class ShareCategoryInput(
    val categoryUid: UUID,
    val name: String,
    val color: String?,
    val icon: String?,
    val sectionsEnabled: Boolean,
    val rank: String,
    val createdAtMs: Long?,
)

/**
 * Domain summary returned after enabling sharing on a category.
 */
data class SharedCategorySummary(
    val categoryUid: UUID,
    val name: String,
    val color: String?,
    val icon: String?,
    val role: CategoryRole,
    val version: Long,
    val rank: String,
    val sharedAt: Instant,
    val memberCount: Int,
)

/**
 * Zero-PII membership record visible to current members of a shared category.
 */
data class CategoryMember(
    val accountId: UUID,
    val role: CategoryRole,
    val joinedAt: Instant,
)

enum class ClaimOwnerOutcome {
    CLAIMED,
    ALREADY_OWNER,
    OWNED_BY_OTHER,
    TOMBSTONED,
    INBOX_FORBIDDEN,
}

sealed interface MemberUpdateResult {
    data class Updated(
        val member: CategoryMember,
    ) : MemberUpdateResult

    data object NotFound : MemberUpdateResult

    data object Forbidden : MemberUpdateResult

    data object TargetNotFound : MemberUpdateResult

    data object CannotModifyOwner : MemberUpdateResult
}

enum class RemoveMemberOutcome {
    REMOVED,
    NOT_FOUND,
    FORBIDDEN,
    TARGET_NOT_FOUND,
    CANNOT_REMOVE_OWNER,
}

enum class LeaveOutcome {
    LEFT,
    NOT_FOUND,
    OWNER_CANNOT_LEAVE,
}

enum class UnshareOutcome {
    UNSHARED,
    NOT_FOUND,
    FORBIDDEN,
}

object SharingConstants {
    const val DEFAULT_CATEGORY_RANK = "a0"
}
