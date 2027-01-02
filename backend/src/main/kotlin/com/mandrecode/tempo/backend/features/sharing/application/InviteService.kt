package com.mandrecode.tempo.backend.features.sharing.application

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.http.ApiException
import com.mandrecode.tempo.backend.core.http.ConflictException
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.FieldError
import com.mandrecode.tempo.backend.core.http.ForbiddenException
import com.mandrecode.tempo.backend.core.http.InvalidRequestException
import com.mandrecode.tempo.backend.core.http.NotFoundException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.core.http.ValidationException
import com.mandrecode.tempo.backend.features.accounts.auth.DevicePrincipal
import com.mandrecode.tempo.backend.features.accounts.domain.repository.DeviceRepository
import com.mandrecode.tempo.backend.features.sharing.domain.model.CategoryInvite
import com.mandrecode.tempo.backend.features.sharing.domain.model.CreateInviteOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.CreateInviteParams
import com.mandrecode.tempo.backend.features.sharing.domain.model.CreatedCategoryInvite
import com.mandrecode.tempo.backend.features.sharing.domain.model.InviteConstants
import com.mandrecode.tempo.backend.features.sharing.domain.model.ListInvitesResult
import com.mandrecode.tempo.backend.features.sharing.domain.model.RedeemInviteResult
import com.mandrecode.tempo.backend.features.sharing.domain.model.RevokeInviteOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.backend.features.sharing.domain.repository.InviteRepository
import com.mandrecode.tempo.backend.features.sharing.domain.service.InviteTokenCodec
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryInviteCreatedResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryInviteListResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.CreateCategoryInviteRequestDto
import com.mandrecode.tempo.backend.features.sharing.dto.InviteDtoMapper.toDto
import com.mandrecode.tempo.backend.features.sharing.dto.InvitePreviewResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.InviteRedeemResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.InviteTokenRequestDto
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val INBOX_NOT_SHAREABLE_DETAIL = "The default Inbox category cannot be shared or synced."
private const val OWNER_REQUIRED_DETAIL = "Only the category owner can manage invites."
private const val CATEGORY_NOT_FOUND_DETAIL = "Shared category not found."
private const val INVITE_NOT_FOUND_DETAIL = "Invite not found or no longer active."
private const val ALREADY_MEMBER_DETAIL = "You are already a member of this shared category."
private const val INVALID_TOKEN_REQUEST_DETAIL = "Invite token must be between 1 and 128 characters."
private const val SESSION_REVOKED_DETAIL = "Device session is no longer active."

/**
 * Persistence collaborators required by [InviteService].
 */
data class InviteStores(
    val databaseClient: DatabaseClient,
    val devices: DeviceRepository,
    val inviteRepository: InviteRepository,
)

/**
 * Orchestrates owner-only invite creation, active listing, immediate revocation, unauthenticated
 * anti-enumeration preview, and authenticated atomic redemption (`#299`).
 */
class InviteService(
    private val stores: InviteStores,
    private val tokenCodec: InviteTokenCodec,
    private val inviteBaseUrl: String,
    private val clock: () -> Instant = { Clock.System.now() },
    private val uuidGenerator: () -> UUID = { UUID.randomUUID() },
) {
    suspend fun createInvite(
        principal: DevicePrincipal,
        categoryUid: UUID,
        request: CreateCategoryInviteRequestDto,
    ): CategoryInviteCreatedResponseDto {
        val validated = validateCreateRequest(request)
        val now = clock()
        val expiresAt = now + validated.expiresInSeconds.seconds
        val inviteId = uuidGenerator()
        val rawToken = tokenCodec.generateToken()
        val tokenHash = tokenCodec.hashToken(rawToken)
        val params =
            CreateInviteParams(
                inviteId = inviteId,
                categoryUid = categoryUid,
                tokenHash = tokenHash,
                role = validated.role,
                createdAt = now,
                expiresAt = expiresAt,
                maxUses = validated.maxUses,
            )
        val outcome =
            stores.databaseClient.inAccountTransaction(principal.accountId) {
                // Verify active device before Inbox check so revoked sessions always receive 401.
                requireActiveDevice(this, principal.deviceId)
                if (categoryUid == SyncConstants.INBOX_CATEGORY_UID) {
                    CreateInviteOutcome.INBOX_FORBIDDEN
                } else {
                    stores.inviteRepository.createInvite(this, params)
                }
            }
        if (outcome != CreateInviteOutcome.CREATED) {
            throw createInviteFailureException(outcome)
        }
        val invite =
            CategoryInvite(
                inviteId = inviteId,
                categoryUid = categoryUid,
                role = validated.role,
                createdAt = now,
                expiresAt = expiresAt,
                maxUses = validated.maxUses,
                useCount = 0,
            )
        val inviteUrl = tokenCodec.buildInviteUrl(inviteBaseUrl, rawToken)
        return CreatedCategoryInvite(invite = invite, token = rawToken, inviteUrl = inviteUrl).toDto()
    }

    suspend fun listInvites(
        principal: DevicePrincipal,
        categoryUid: UUID,
    ): CategoryInviteListResponseDto {
        val now = clock()
        val result =
            stores.databaseClient.inAccountTransaction(
                accountId = principal.accountId,
                readOnlySnapshot = true,
            ) {
                requireActiveDevice(this, principal.deviceId)
                stores.inviteRepository.listActiveInvites(this, categoryUid, now)
            }
        return when (result) {
            is ListInvitesResult.Success -> {
                CategoryInviteListResponseDto(
                    categoryUid = categoryUid.toString(),
                    invites = result.invites.map { it.toDto() },
                )
            }

            ListInvitesResult.NotFound -> {
                throw NotFoundException(CATEGORY_NOT_FOUND_DETAIL)
            }

            ListInvitesResult.Forbidden -> {
                throw ForbiddenException(OWNER_REQUIRED_DETAIL)
            }
        }
    }

    suspend fun revokeInvite(
        principal: DevicePrincipal,
        categoryUid: UUID,
        inviteId: UUID,
    ) {
        val now = clock()
        val outcome =
            stores.databaseClient.inAccountTransaction(principal.accountId) {
                requireActiveDevice(this, principal.deviceId)
                stores.inviteRepository.revokeInvite(this, categoryUid, inviteId, now)
            }
        if (outcome != RevokeInviteOutcome.REVOKED) {
            throw revokeInviteFailureException(outcome)
        }
    }

    suspend fun previewInvite(request: InviteTokenRequestDto): InvitePreviewResponseDto {
        val token = validateTokenRequest(request)
        if (!tokenCodec.isValidTokenSyntax(token)) {
            throw NotFoundException(INVITE_NOT_FOUND_DETAIL)
        }
        val tokenHash = tokenCodec.hashToken(token)
        val now = clock()
        val preview =
            stores.databaseClient.inSystemTransaction {
                stores.inviteRepository.previewInvite(this, tokenHash, now)
            } ?: throw NotFoundException(INVITE_NOT_FOUND_DETAIL)
        return preview.toDto()
    }

    suspend fun redeemInvite(
        principal: DevicePrincipal,
        request: InviteTokenRequestDto,
    ): InviteRedeemResponseDto {
        val token = validateTokenRequest(request)
        val now = clock()
        val result =
            stores.databaseClient.inAccountTransaction(principal.accountId) {
                // Verify active device before token syntax/lookup so revoked sessions always receive 401.
                requireActiveDevice(this, principal.deviceId)
                if (!tokenCodec.isValidTokenSyntax(token)) {
                    RedeemInviteResult.InvalidOrInactive
                } else {
                    stores.inviteRepository.redeemInvite(this, tokenCodec.hashToken(token), now)
                }
            }
        return when (result) {
            is RedeemInviteResult.Redeemed -> result.membership.toDto()
            RedeemInviteResult.InvalidOrInactive -> throw NotFoundException(INVITE_NOT_FOUND_DETAIL)
            RedeemInviteResult.AlreadyMember -> throw ConflictException(ALREADY_MEMBER_DETAIL)
        }
    }

    private fun requireActiveDevice(
        scope: AccountTransactionScope,
        deviceId: UUID,
    ) {
        stores.devices.findById(scope, deviceId) ?: throw UnauthorizedException(SESSION_REVOKED_DETAIL)
    }
}

private data class ValidatedCreateInviteRequest(
    val role: ShareableRole,
    val expiresInSeconds: Int,
    val maxUses: Int?,
)

private fun createInviteFailureException(outcome: CreateInviteOutcome): RuntimeException =
    when (outcome) {
        CreateInviteOutcome.INBOX_FORBIDDEN -> ApiException(ErrorCode.INBOX_NOT_SHAREABLE, INBOX_NOT_SHAREABLE_DETAIL)
        CreateInviteOutcome.NOT_FOUND -> NotFoundException(CATEGORY_NOT_FOUND_DETAIL)
        CreateInviteOutcome.FORBIDDEN -> ForbiddenException(OWNER_REQUIRED_DETAIL)
        CreateInviteOutcome.CREATED -> error("Unexpected CREATED outcome")
    }

private fun revokeInviteFailureException(outcome: RevokeInviteOutcome): RuntimeException =
    when (outcome) {
        RevokeInviteOutcome.NOT_FOUND -> NotFoundException(CATEGORY_NOT_FOUND_DETAIL)
        RevokeInviteOutcome.INVITE_NOT_FOUND -> NotFoundException(INVITE_NOT_FOUND_DETAIL)
        RevokeInviteOutcome.FORBIDDEN -> ForbiddenException(OWNER_REQUIRED_DETAIL)
        RevokeInviteOutcome.REVOKED -> error("Unexpected REVOKED outcome")
    }

private fun validateCreateRequest(request: CreateCategoryInviteRequestDto): ValidatedCreateInviteRequest {
    val errors = mutableListOf<FieldError>()
    val role = ShareableRole.parse(request.role)
    if (role == null) {
        errors += FieldError("role", "Must be EDITOR or VIEWER.")
    }
    if (request.expiresInSeconds !in InviteConstants.MIN_EXPIRES_IN_SECONDS..InviteConstants.MAX_EXPIRES_IN_SECONDS) {
        errors +=
            FieldError(
                "expiresInSeconds",
                "Must be between ${InviteConstants.MIN_EXPIRES_IN_SECONDS} and " +
                    "${InviteConstants.MAX_EXPIRES_IN_SECONDS} seconds.",
            )
    }
    if (request.maxUses != null && request.maxUses !in InviteConstants.MIN_MAX_USES..InviteConstants.MAX_MAX_USES) {
        errors +=
            FieldError(
                "maxUses",
                "Must be null or between ${InviteConstants.MIN_MAX_USES} and ${InviteConstants.MAX_MAX_USES}.",
            )
    }
    if (errors.isNotEmpty()) {
        throw ValidationException(errors)
    }
    return ValidatedCreateInviteRequest(
        role = checkNotNull(role),
        expiresInSeconds = request.expiresInSeconds,
        maxUses = request.maxUses,
    )
}

private fun validateTokenRequest(request: InviteTokenRequestDto): String {
    val token = request.token
    if (token.isEmpty() || token.length > InviteConstants.MAX_TOKEN_LENGTH) {
        throw InvalidRequestException(INVALID_TOKEN_REQUEST_DETAIL)
    }
    return token
}
