package com.mandrecode.tempo.features.sharing.domain.model

import kotlin.time.Instant

/**
 * Shared category membership roles matching `api/openapi.yaml` (`CategoryRole`).
 */
enum class CategoryRole {
    OWNER,
    EDITOR,
    VIEWER,
    ;

    val canEditCategory: Boolean
        get() = this == OWNER

    val canDeleteCategory: Boolean
        get() = this == OWNER

    val canManageMembers: Boolean
        get() = this == OWNER

    val canWriteChildren: Boolean
        get() = this == OWNER || this == EDITOR

    val canSetAsDefault: Boolean
        get() = this == OWNER || this == EDITOR

    companion object {
        fun fromWireName(raw: String): CategoryRole? = entries.firstOrNull { it.name == raw }
    }
}

/** Non-owner roles assignable when updating a member's access level. */
enum class ShareableRole {
    EDITOR,
    VIEWER,
}

/** Summary returned when a category is shared with the server. */
data class SharedCategorySummary(
    val categoryUid: String,
    val name: String,
    val color: String?,
    val icon: String?,
    val role: CategoryRole,
    val version: Long,
    val rank: String,
    val sharedAt: Instant,
    val memberCount: Int,
)

/** Zero-PII membership entry for a shared category. */
data class CategoryMember(
    val accountId: String,
    val role: CategoryRole,
    val joinedAt: Instant,
    val isCurrent: Boolean,
)

/** Machine-readable failures returned by sharing operations. */
sealed class SharingError {
    data object Disabled : SharingError()

    data object NotSignedIn : SharingError()

    data object SessionRevoked : SharingError()

    data object InboxNotShareable : SharingError()

    data object Forbidden : SharingError()

    data object NotFound : SharingError()

    data object Conflict : SharingError()

    data class ValidationFailed(
        val code: String? = null,
    ) : SharingError()

    data class RateLimited(
        val retryAfterSeconds: Long? = null,
    ) : SharingError()

    data class ServerError(
        val statusCode: Int,
        val code: String? = null,
        val retryable: Boolean = true,
    ) : SharingError()

    data object NetworkError : SharingError()
}

sealed interface SharingResult<out T> {
    data class Success<out T>(
        val data: T,
    ) : SharingResult<T>

    data class Failure(
        val error: SharingError,
    ) : SharingResult<Nothing>
}
