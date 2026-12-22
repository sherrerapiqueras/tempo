package com.mandrecode.tempo.backend.features.accounts.auth

import com.mandrecode.tempo.backend.core.http.AccountMergeRequiredException
import com.mandrecode.tempo.backend.core.http.ApiException
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.InvalidRequestException
import com.mandrecode.tempo.backend.core.http.NotFoundException
import com.mandrecode.tempo.backend.core.http.ServiceUnavailableException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider
import com.mandrecode.tempo.backend.features.accounts.domain.repository.AccountRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.DeviceRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.LinkedIdentityRepository
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkOutcome
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkResponse
import com.mandrecode.tempo.backend.features.accounts.dto.AccountSummaryResponse
import com.mandrecode.tempo.backend.features.accounts.dto.AuthTokensResponse
import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import java.sql.SQLException
import java.util.UUID
import kotlin.time.Clock

/**
 * Orchestrates account summary retrieval, zero-PII OIDC identity linking, conflict-safe account
 * switching/merging, and fresh-device sign-in recovery.
 */
class AccountLinkingService(
    private val accountRepository: AccountRepository,
    private val deviceRepository: DeviceRepository,
    private val linkedIdentityRepository: LinkedIdentityRepository,
    private val tokenService: TokenService,
    private val verifiers: Map<IdentityProvider, OidcTokenVerifier>,
    private val mergeParticipants: List<AccountMergeParticipant> = emptyList(),
) {
    suspend fun getAccountSummary(principal: DevicePrincipal): AccountSummaryResponse {
        requireActiveCallerDevice(principal)
        val account =
            accountRepository.findById(principal.accountId)
                ?: throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
        val linkedProviders =
            linkedIdentityRepository
                .listProvidersForAccount(principal.accountId)
                .map { it.wireName }
        val deviceCount = deviceRepository.listForAccount(principal.accountId).size
        return AccountSummaryResponse(
            accountId = account.id.toString(),
            createdAt = account.createdAt.toString(),
            linkedProviders = linkedProviders,
            deviceCount = deviceCount,
        )
    }

    suspend fun linkIdentity(
        principal: DevicePrincipal,
        providerRaw: String,
        idToken: String,
        confirmMerge: Boolean,
    ): AccountLinkResponse {
        requireActiveCallerDevice(principal)
        val verified = verifyIdentityToken(providerRaw = providerRaw, idToken = idToken)
        val existingOwnerId =
            linkedIdentityRepository.resolveAccountByLinkedIdentity(
                provider = verified.provider,
                providerSubject = verified.subject,
            )

        return when (existingOwnerId) {
            null -> {
                linkUnclaimedIdentity(principal, verified)
            }

            principal.accountId -> {
                buildCurrentAccountResponse(principal.accountId, AccountLinkOutcome.ALREADY_LINKED)
            }

            else -> {
                handleCrossAccountConflict(
                    principal = principal,
                    targetAccountId = existingOwnerId,
                    confirmMerge = confirmMerge,
                )
            }
        }
    }

    suspend fun signIn(
        providerRaw: String,
        idToken: String,
    ): AuthTokensResponse {
        val verified = verifyIdentityToken(providerRaw = providerRaw, idToken = idToken)
        val accountId =
            linkedIdentityRepository.resolveAccountByLinkedIdentity(
                provider = verified.provider,
                providerSubject = verified.subject,
            ) ?: throw NotFoundException(detail = UNLINKED_IDENTITY_DETAIL)

        val deviceId = UUID.randomUUID()
        val now = Clock.System.now()
        val refreshToken = tokenService.issueRefreshToken(accountId = accountId, deviceId = deviceId)
        deviceRepository.register(
            accountId = accountId,
            deviceId = deviceId,
            refreshTokenHash = refreshToken.hash,
            now = now,
        )
        val accessToken = tokenService.issueAccessToken(accountId = accountId, deviceId = deviceId)
        return AuthTokensResponse(
            accountId = accountId.toString(),
            deviceId = deviceId.toString(),
            accessToken = accessToken.token,
            refreshToken = refreshToken.rawToken,
            expiresAt = accessToken.expiresAt.toString(),
        )
    }

    private suspend fun linkUnclaimedIdentity(
        principal: DevicePrincipal,
        verified: VerifiedOidcIdentity,
    ): AccountLinkResponse =
        try {
            linkedIdentityRepository.link(
                accountId = principal.accountId,
                provider = verified.provider,
                providerSubject = verified.subject,
            )
            buildCurrentAccountResponse(principal.accountId, AccountLinkOutcome.LINKED)
        } catch (ex: ExposedSQLException) {
            handleLinkSqlFailure(ex, principal, verified)
        } catch (ex: SQLException) {
            handleLinkSqlFailure(ex, principal, verified)
        }

    private suspend fun handleLinkSqlFailure(
        ex: Throwable,
        principal: DevicePrincipal,
        verified: VerifiedOidcIdentity,
    ): AccountLinkResponse {
        if (!isUniqueViolation(ex)) {
            throw ex
        }
        val currentOwner =
            linkedIdentityRepository.resolveAccountByLinkedIdentity(
                provider = verified.provider,
                providerSubject = verified.subject,
            )
        return if (currentOwner == principal.accountId) {
            buildCurrentAccountResponse(principal.accountId, AccountLinkOutcome.ALREADY_LINKED)
        } else {
            throw ApiException(
                errorCode = ErrorCode.CONFLICT,
                detail = IDENTITY_CONFLICT_DETAIL,
            )
        }
    }

    private suspend fun handleCrossAccountConflict(
        principal: DevicePrincipal,
        targetAccountId: UUID,
        confirmMerge: Boolean,
    ): AccountLinkResponse {
        val hasCloudData = mergeParticipants.any { it.hasCloudData(principal.accountId) }
        val outcome =
            if (hasCloudData) {
                if (!confirmMerge) {
                    throw AccountMergeRequiredException()
                }
                mergeParticipants.forEach { participant ->
                    participant.mergeInto(
                        sourceAccountId = principal.accountId,
                        targetAccountId = targetAccountId,
                    )
                }
                AccountLinkOutcome.MERGED
            } else {
                AccountLinkOutcome.SWITCHED
            }

        linkedIdentityRepository.mergeAccountCore(
            sourceAccountId = principal.accountId,
            targetAccountId = targetAccountId,
        )

        val newRefreshToken =
            tokenService.issueRefreshToken(
                accountId = targetAccountId,
                deviceId = principal.deviceId,
            )
        deviceRepository.updateRefreshTokenAndLastSeen(
            accountId = targetAccountId,
            deviceId = principal.deviceId,
            refreshTokenHash = newRefreshToken.hash,
            lastSeenAt = Clock.System.now(),
        ) ?: throw ApiException(
            errorCode = ErrorCode.CONFLICT,
            detail = IDENTITY_CONFLICT_DETAIL,
        )
        val accessToken =
            tokenService.issueAccessToken(
                accountId = targetAccountId,
                deviceId = principal.deviceId,
            )
        val linkedProviders =
            linkedIdentityRepository
                .listProvidersForAccount(targetAccountId)
                .map { it.wireName }
        return AccountLinkResponse(
            outcome = outcome,
            accountId = targetAccountId.toString(),
            linkedProviders = linkedProviders,
            deviceId = principal.deviceId.toString(),
            accessToken = accessToken.token,
            refreshToken = newRefreshToken.rawToken,
            tokenType = TokenService.TOKEN_TYPE_BEARER,
            expiresAt = accessToken.expiresAt.toString(),
        )
    }

    private suspend fun buildCurrentAccountResponse(
        accountId: UUID,
        outcome: AccountLinkOutcome,
    ): AccountLinkResponse {
        val linkedProviders =
            linkedIdentityRepository
                .listProvidersForAccount(accountId)
                .map { it.wireName }
        return AccountLinkResponse(
            outcome = outcome,
            accountId = accountId.toString(),
            linkedProviders = linkedProviders,
        )
    }

    private suspend fun verifyIdentityToken(
        providerRaw: String,
        idToken: String,
    ): VerifiedOidcIdentity {
        if (idToken.isBlank()) {
            throw InvalidRequestException(detail = BLANK_ID_TOKEN_DETAIL)
        }
        val verifier = resolveVerifier(providerRaw)
        return verifier.verify(idToken)
    }

    private fun resolveVerifier(providerRaw: String): OidcTokenVerifier {
        val provider =
            IdentityProvider.parse(providerRaw)
                ?: throw InvalidRequestException(detail = UNSUPPORTED_PROVIDER_DETAIL)
        return verifiers[provider]
            ?: throw ServiceUnavailableException(detail = "${provider.wireName} sign-in is not configured.")
    }

    private suspend fun requireActiveCallerDevice(principal: DevicePrincipal) {
        deviceRepository.findById(
            accountId = principal.accountId,
            deviceId = principal.deviceId,
        ) ?: throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
    }

    private fun isUniqueViolation(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is SQLException && current.sqlState == PG_UNIQUE_VIOLATION_STATE) {
                return true
            }
            current = current.cause
        }
        return false
    }

    companion object {
        private const val PG_UNIQUE_VIOLATION_STATE = "23505"
        private const val SESSION_REVOKED_DETAIL = "Device session is no longer active."
        private const val UNSUPPORTED_PROVIDER_DETAIL = "Unsupported identity provider."
        private const val BLANK_ID_TOKEN_DETAIL = "Identity token must not be blank."
        private const val UNLINKED_IDENTITY_DETAIL = "No account is linked to this identity."
        private const val IDENTITY_CONFLICT_DETAIL = "This identity could not be linked due to a conflict."
    }
}
