package com.mandrecode.tempo.backend.features.accounts.auth

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.DatabaseClient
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
import java.security.MessageDigest
import java.sql.SQLException
import java.util.UUID
import kotlin.time.Clock

/**
 * Persistence and transaction collaborators required by [AccountLinkingService].
 */
data class AccountLinkingStores(
    val databaseClient: DatabaseClient,
    val accounts: AccountRepository,
    val devices: DeviceRepository,
    val linkedIdentities: LinkedIdentityRepository,
)

/**
 * Orchestrates account summary retrieval, zero-PII OIDC identity linking, conflict-safe atomic
 * account switching/merging, and fresh-device sign-in recovery.
 */
class AccountLinkingService(
    private val stores: AccountLinkingStores,
    private val tokenService: TokenService,
    private val verifiers: Map<IdentityProvider, OidcTokenVerifier>,
    private val mergeParticipants: List<AccountMergeParticipant> = emptyList(),
) {
    suspend fun getAccountSummary(principal: DevicePrincipal): AccountSummaryResponse =
        stores.databaseClient.inAccountTransaction(
            accountId = principal.accountId,
            readOnlySnapshot = true,
        ) {
            requireActiveCallerDeviceInTx(stores.devices, this, principal.deviceId)
            val account =
                stores.accounts.findById(this)
                    ?: throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
            val linkedProviders =
                stores.linkedIdentities
                    .listProvidersForAccount(this)
                    .map { it.wireName }
            val deviceCount = stores.devices.countForAccount(this)
            AccountSummaryResponse(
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
        nonce: String? = null,
    ): AccountLinkResponse {
        requireActiveCallerDevice(principal)
        val verified = verifyIdentityToken(providerRaw = providerRaw, idToken = idToken, rawNonce = nonce)
        val existingOwnerId =
            stores.linkedIdentities.resolveAccountByLinkedIdentity(
                provider = verified.provider,
                providerSubject = verified.subject,
            )

        return when (existingOwnerId) {
            null -> {
                linkUnclaimedIdentity(principal, verified)
            }

            principal.accountId -> {
                // Re-verify caller device and read linked providers atomically after remote JWKS verification.
                val linkedProviders =
                    stores.databaseClient.inAccountTransaction(
                        accountId = principal.accountId,
                        readOnlySnapshot = true,
                    ) {
                        requireActiveCallerDeviceInTx(stores.devices, this, principal.deviceId)
                        stores.linkedIdentities
                            .listProvidersForAccount(this)
                            .map { it.wireName }
                    }
                AccountLinkResponse(
                    outcome = AccountLinkOutcome.ALREADY_LINKED,
                    accountId = principal.accountId.toString(),
                    linkedProviders = linkedProviders,
                )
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
        nonce: String? = null,
    ): AuthTokensResponse {
        val verified = verifyIdentityToken(providerRaw = providerRaw, idToken = idToken, rawNonce = nonce)
        val accountId =
            stores.linkedIdentities.resolveAccountByLinkedIdentity(
                provider = verified.provider,
                providerSubject = verified.subject,
            ) ?: throw NotFoundException(detail = UNLINKED_IDENTITY_DETAIL)

        val deviceId = UUID.randomUUID()
        val refreshToken = tokenService.issueRefreshToken(accountId = accountId, deviceId = deviceId)
        registerDeviceForSignIn(stores.devices, accountId, deviceId, refreshToken.hash, Clock.System.now())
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
            val linkedProviders =
                stores.databaseClient.inAccountTransaction(principal.accountId) {
                    // Re-verify caller device inside the transaction after remote JWKS verification.
                    requireActiveCallerDeviceInTx(stores.devices, this, principal.deviceId)
                    stores.linkedIdentities.link(
                        scope = this,
                        provider = verified.provider,
                        providerSubject = verified.subject,
                    )
                    stores.linkedIdentities
                        .listProvidersForAccount(this)
                        .map { it.wireName }
                }
            AccountLinkResponse(
                outcome = AccountLinkOutcome.LINKED,
                accountId = principal.accountId.toString(),
                linkedProviders = linkedProviders,
            )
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
        val sqlState = findSqlState(ex)
        if (sqlState != PG_UNIQUE_VIOLATION_STATE) {
            throw mapLinkNonUniqueSqlError(ex, sqlState)
        }
        val currentOwner =
            stores.linkedIdentities.resolveAccountByLinkedIdentity(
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
        val newRefreshToken =
            tokenService.issueRefreshToken(
                accountId = targetAccountId,
                deviceId = principal.deviceId,
            )
        val now = Clock.System.now()
        val (outcome, linkedProviders) =
            try {
                stores.databaseClient.inAccountTransaction(principal.accountId) {
                    executeAtomicMerge(
                        scope = this,
                        targetAccountId = targetAccountId,
                        callerDeviceId = principal.deviceId,
                        confirmMerge = confirmMerge,
                        newRefreshTokenHash = newRefreshToken.hash,
                        now = now,
                    )
                }
            } catch (ex: ExposedSQLException) {
                throw mapConcurrentMergeSqlError(ex)
            } catch (ex: SQLException) {
                throw mapConcurrentMergeSqlError(ex)
            }
        val accessToken =
            tokenService.issueAccessToken(
                accountId = targetAccountId,
                deviceId = principal.deviceId,
            )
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

    private fun executeAtomicMerge(
        scope: AccountTransactionScope,
        targetAccountId: UUID,
        callerDeviceId: UUID,
        confirmMerge: Boolean,
        newRefreshTokenHash: String,
        now: kotlin.time.Instant,
    ): Pair<AccountLinkOutcome, List<String>> {
        // Re-verify caller device inside the transaction after remote JWKS verification.
        requireActiveCallerDeviceInTx(stores.devices, scope, callerDeviceId)
        val hasCloudData = mergeParticipants.any { it.hasCloudData(scope) }
        val outcome =
            if (hasCloudData) {
                if (!confirmMerge) {
                    throw AccountMergeRequiredException()
                }
                mergeParticipants.forEach { participant ->
                    participant.mergeInto(
                        scope = scope,
                        targetAccountId = targetAccountId,
                    )
                }
                AccountLinkOutcome.MERGED
            } else {
                AccountLinkOutcome.SWITCHED
            }

        stores.linkedIdentities.mergeAccountCore(
            scope = scope,
            targetAccountId = targetAccountId,
            callerDeviceId = callerDeviceId,
        )

        val targetProviders =
            scope.withAccountContext(targetAccountId) { targetScope ->
                stores.devices.updateRefreshTokenAndLastSeen(
                    scope = targetScope,
                    deviceId = callerDeviceId,
                    refreshTokenHash = newRefreshTokenHash,
                    lastSeenAt = now,
                    clearPreviousToken = true,
                ) ?: throw ApiException(
                    errorCode = ErrorCode.CONFLICT,
                    detail = IDENTITY_CONFLICT_DETAIL,
                )
                stores.linkedIdentities
                    .listProvidersForAccount(targetScope)
                    .map { it.wireName }
            }
        return outcome to targetProviders
    }

    private suspend fun buildCurrentAccountResponse(
        accountId: UUID,
        outcome: AccountLinkOutcome,
    ): AccountLinkResponse {
        val linkedProviders =
            stores.linkedIdentities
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
        rawNonce: String?,
    ): VerifiedOidcIdentity {
        if (idToken.isBlank()) {
            throw InvalidRequestException(detail = BLANK_ID_TOKEN_DETAIL)
        }
        val expectedNonce =
            rawNonce?.let { candidate ->
                if (candidate.isBlank() || candidate.length > MAX_NONCE_LENGTH) {
                    throw InvalidRequestException(detail = INVALID_NONCE_DETAIL)
                }
                sha256Hex(candidate)
            }
        val verifier = resolveVerifier(providerRaw)
        return verifier.verify(idToken = idToken, expectedNonce = expectedNonce)
    }

    private fun resolveVerifier(providerRaw: String): OidcTokenVerifier {
        val provider =
            IdentityProvider.parse(providerRaw)
                ?: throw InvalidRequestException(detail = UNSUPPORTED_PROVIDER_DETAIL)
        return verifiers[provider]
            ?: throw ServiceUnavailableException(detail = "${provider.wireName} sign-in is not configured.")
    }

    private suspend fun requireActiveCallerDevice(principal: DevicePrincipal) {
        stores.devices.findById(
            accountId = principal.accountId,
            deviceId = principal.deviceId,
        ) ?: throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
    }

    companion object {
        internal const val MAX_NONCE_LENGTH = 256

        internal fun sha256Hex(raw: String): String =
            MessageDigest
                .getInstance("SHA-256")
                .digest(raw.toByteArray(Charsets.UTF_8))
                .toHexString()
    }
}

private const val PG_UNIQUE_VIOLATION_STATE = "23505"
private const val PG_FOREIGN_KEY_VIOLATION_STATE = "23503"
private const val PG_NO_DATA_FOUND_STATE = "P0002"
private const val SESSION_REVOKED_DETAIL = "Device session is no longer active."
private const val UNSUPPORTED_PROVIDER_DETAIL = "Unsupported identity provider."
private const val BLANK_ID_TOKEN_DETAIL = "Identity token must not be blank."
private const val INVALID_NONCE_DETAIL =
    "Nonce must not be blank or exceed ${AccountLinkingService.MAX_NONCE_LENGTH} characters."
private const val UNLINKED_IDENTITY_DETAIL = "No account is linked to this identity."
private const val IDENTITY_CONFLICT_DETAIL = "This identity could not be linked due to a conflict."

private suspend fun registerDeviceForSignIn(
    devices: DeviceRepository,
    accountId: UUID,
    deviceId: UUID,
    refreshTokenHash: String,
    now: kotlin.time.Instant,
) {
    try {
        devices.register(
            accountId = accountId,
            deviceId = deviceId,
            refreshTokenHash = refreshTokenHash,
            now = now,
        )
    } catch (ex: ExposedSQLException) {
        throw mapConcurrentSignInSqlError(ex)
    } catch (ex: SQLException) {
        throw mapConcurrentSignInSqlError(ex)
    }
}

private fun requireActiveCallerDeviceInTx(
    devices: DeviceRepository,
    scope: AccountTransactionScope,
    deviceId: UUID,
) {
    devices.findById(
        scope = scope,
        deviceId = deviceId,
    ) ?: throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
}

private fun mapLinkNonUniqueSqlError(
    ex: Throwable,
    sqlState: String?,
): Throwable =
    when (sqlState) {
        PG_FOREIGN_KEY_VIOLATION_STATE, PG_NO_DATA_FOUND_STATE -> {
            UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
        }

        else -> {
            ex
        }
    }

private fun mapConcurrentSignInSqlError(ex: Throwable): Throwable =
    when (findSqlState(ex)) {
        PG_FOREIGN_KEY_VIOLATION_STATE, PG_NO_DATA_FOUND_STATE -> {
            NotFoundException(detail = UNLINKED_IDENTITY_DETAIL)
        }

        else -> {
            ex
        }
    }

private fun mapConcurrentMergeSqlError(ex: Throwable): Throwable {
    val sqlError = findSqlException(ex)
    return when (sqlError?.sqlState) {
        PG_NO_DATA_FOUND_STATE -> {
            val message = sqlError.message.orEmpty()
            if (message.contains("Source account") || message.contains("Caller device")) {
                UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
            } else {
                ApiException(
                    errorCode = ErrorCode.CONFLICT,
                    detail = IDENTITY_CONFLICT_DETAIL,
                )
            }
        }

        PG_FOREIGN_KEY_VIOLATION_STATE -> {
            ApiException(
                errorCode = ErrorCode.CONFLICT,
                detail = IDENTITY_CONFLICT_DETAIL,
            )
        }

        else -> {
            ex
        }
    }
}

private fun findSqlState(error: Throwable): String? = findSqlException(error)?.sqlState

private fun findSqlException(error: Throwable): SQLException? {
    var current: Throwable? = error
    while (current != null) {
        if (current is SQLException && current.sqlState != null) {
            return current
        }
        current = current.cause
    }
    return null
}
