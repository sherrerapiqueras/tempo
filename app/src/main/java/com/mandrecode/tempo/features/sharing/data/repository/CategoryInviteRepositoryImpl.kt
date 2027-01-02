package com.mandrecode.tempo.features.sharing.data.repository

import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAuthenticatedExecutor
import com.mandrecode.tempo.features.sharing.data.remote.CategoryInviteCreatedResponseDto
import com.mandrecode.tempo.features.sharing.data.remote.CategoryInviteDto
import com.mandrecode.tempo.features.sharing.data.remote.CreateCategoryInviteRequestDto
import com.mandrecode.tempo.features.sharing.data.remote.InviteApiClient
import com.mandrecode.tempo.features.sharing.data.remote.InvitePreviewResponseDto
import com.mandrecode.tempo.features.sharing.data.remote.InviteRedeemResponseDto
import com.mandrecode.tempo.features.sharing.data.remote.InviteTokenRequestDto
import com.mandrecode.tempo.features.sharing.domain.model.CategoryInvite
import com.mandrecode.tempo.features.sharing.domain.model.CreatedCategoryInvite
import com.mandrecode.tempo.features.sharing.domain.model.InvitePreview
import com.mandrecode.tempo.features.sharing.domain.model.RedeemedCategoryInvite
import com.mandrecode.tempo.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.features.sharing.domain.model.SharingError
import com.mandrecode.tempo.features.sharing.domain.model.SharingResult
import com.mandrecode.tempo.features.sharing.domain.repository.CategoryInviteRepository
import com.mandrecode.tempo.features.sync.domain.repository.SyncScheduler
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Instant

/**
 * Ktor implementation of [CategoryInviteRepository] gated by [FeatureFlag.CLOUD_ACCOUNT] (`#299`).
 *
 * Triggers [SyncScheduler] side effects strictly after successful network redemption.
 */
@Singleton
class CategoryInviteRepositoryImpl
    @Inject
    constructor(
        private val apiClient: InviteApiClient,
        private val authenticatedExecutor: CloudAuthenticatedExecutor,
        private val featureFlags: FeatureFlags,
        private val syncScheduler: SyncScheduler,
    ) : CategoryInviteRepository {
        override suspend fun createInvite(
            categoryUid: String,
            role: ShareableRole,
            expiresInSeconds: Int,
            maxUses: Int?,
        ): SharingResult<CreatedCategoryInvite> {
            val guardError = guardCategoryAccess(categoryUid)
            if (guardError != null) {
                return SharingResult.Failure(guardError)
            }
            val request =
                CreateCategoryInviteRequestDto(
                    role = role.name,
                    expiresInSeconds = expiresInSeconds,
                    maxUses = maxUses,
                )
            return execute { token -> apiClient.createInvite(token, categoryUid, request) }
                .mapDomain { it.toDomain() }
        }

        override suspend fun listInvites(categoryUid: String): SharingResult<List<CategoryInvite>> {
            val guardError = guardCategoryAccess(categoryUid)
            if (guardError != null) {
                return SharingResult.Failure(guardError)
            }
            return execute { token -> apiClient.listInvites(token, categoryUid) }
                .mapDomain { response -> response.invites.map { it.toDomain() } }
        }

        override suspend fun revokeInvite(
            categoryUid: String,
            inviteId: String,
        ): SharingResult<Unit> {
            val guardError = guardCategoryAccess(categoryUid)
            if (guardError != null) {
                return SharingResult.Failure(guardError)
            }
            return execute { token -> apiClient.revokeInvite(token, categoryUid, inviteId) }
        }

        override suspend fun previewInvite(token: String): SharingResult<InvitePreview> =
            if (!featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)) {
                SharingResult.Failure(SharingError.Disabled)
            } else {
                apiClient
                    .previewInvite(InviteTokenRequestDto(token))
                    .mapDomain { it.toDomain() }
            }

        override suspend fun redeemInvite(token: String): SharingResult<RedeemedCategoryInvite> =
            if (!featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)) {
                SharingResult.Failure(SharingError.Disabled)
            } else {
                val mapped =
                    execute { accessToken ->
                        apiClient.redeemInvite(accessToken, InviteTokenRequestDto(token))
                    }.mapDomain { it.toDomain() }
                if (mapped is SharingResult.Success) {
                    syncScheduler.schedulePeriodicIfActive()
                    syncScheduler.requestImmediateSync()
                }
                mapped
            }

        private fun guardCategoryAccess(categoryUid: String): SharingError? =
            when {
                !featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT) -> SharingError.Disabled
                categoryUid == DEFAULT_INBOX_UID -> SharingError.InboxNotShareable
                else -> null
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
                is CloudResult.Failure -> SharingResult.Failure(cloudResult.error.toInviteSharingError())
            }
        }
    }

private fun CategoryInviteDto.toDomain(): CategoryInvite =
    CategoryInvite(
        inviteId = inviteId,
        categoryUid = categoryUid,
        role = parseShareableRole(role),
        createdAt = Instant.parse(createdAt),
        expiresAt = Instant.parse(expiresAt),
        maxUses = maxUses,
        useCount = useCount,
    )

private fun CategoryInviteCreatedResponseDto.toDomain(): CreatedCategoryInvite =
    CreatedCategoryInvite(
        invite = invite.toDomain(),
        token = token,
        inviteUrl = inviteUrl,
    )

private fun InvitePreviewResponseDto.toDomain(): InvitePreview =
    InvitePreview(
        categoryName = categoryName,
        categoryColor = categoryColor,
        categoryIcon = categoryIcon,
        role = parseShareableRole(role),
        expiresAt = Instant.parse(expiresAt),
    )

private fun InviteRedeemResponseDto.toDomain(): RedeemedCategoryInvite =
    RedeemedCategoryInvite(
        categoryUid = categoryUid,
        categoryName = categoryName,
        role = parseShareableRole(role),
        joinedAt = Instant.parse(joinedAt),
    )

private const val MALFORMED_RESPONSE_STATUS = 502

private inline fun <T, R> SharingResult<T>.mapDomain(transform: (T) -> R): SharingResult<R> =
    when (this) {
        is SharingResult.Success -> {
            try {
                SharingResult.Success(transform(data))
            } catch (_: IllegalArgumentException) {
                SharingResult.Failure(
                    SharingError.ServerError(
                        statusCode = MALFORMED_RESPONSE_STATUS,
                        retryable = false,
                    ),
                )
            }
        }

        is SharingResult.Failure -> {
            this
        }
    }

private fun parseShareableRole(raw: String): ShareableRole =
    ShareableRole.entries.firstOrNull { it.name == raw }
        ?: throw IllegalArgumentException("Unknown shareable role: $raw")

private fun CloudError.toInviteSharingError(): SharingError =
    when (this) {
        CloudError.Disabled -> {
            SharingError.Disabled
        }

        CloudError.NotSignedIn -> {
            SharingError.NotSignedIn
        }

        CloudError.SessionRevoked -> {
            SharingError.SessionRevoked
        }

        CloudError.NetworkError -> {
            SharingError.NetworkError
        }

        is CloudError.RateLimited -> {
            SharingError.RateLimited(retryAfterSeconds)
        }

        is CloudError.ServerError -> {
            SharingError.ServerError(statusCode, code, retryable = statusCode >= 500)
        }

        else -> {
            SharingError.NetworkError
        }
    }
