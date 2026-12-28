package com.mandrecode.tempo.backend.features.accounts.auth

import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.http.NotFoundException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.features.accounts.domain.repository.AccountRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.DeviceRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.RefreshRotationCommand
import com.mandrecode.tempo.backend.features.accounts.domain.repository.RefreshRotationResult
import com.mandrecode.tempo.backend.features.accounts.dto.AuthTokensResponse
import com.mandrecode.tempo.backend.features.accounts.dto.DeviceListResponse
import com.mandrecode.tempo.backend.features.accounts.dto.DeviceSummaryDto
import org.slf4j.LoggerFactory
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Authenticated principal attached to protected Ktor routes after HS256 JWT verification.
 */
data class DevicePrincipal(
    val accountId: UUID,
    val deviceId: UUID,
)

/**
 * Orchestrates anonymous account provisioning, refresh-token rotation with a 5-minute grace
 * window and replay revocation, and authenticated device listing/revocation.
 */
class AccountAuthService(
    private val databaseClient: DatabaseClient,
    private val accountRepository: AccountRepository,
    private val deviceRepository: DeviceRepository,
    private val tokenService: TokenService,
    private val refreshGraceWindow: Duration = DEFAULT_REFRESH_GRACE_WINDOW,
    private val clock: () -> Instant = { Clock.System.now() },
) {
    private val logger = LoggerFactory.getLogger(AccountAuthService::class.java)

    suspend fun createAnonymousAccount(): AuthTokensResponse {
        val accountId = UUID.randomUUID()
        val deviceId = UUID.randomUUID()
        val now = clock()
        val refreshToken = tokenService.issueRefreshToken(accountId = accountId, deviceId = deviceId)

        accountRepository.createWithInitialDevice(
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

    suspend fun refreshTokens(rawRefreshToken: String): AuthTokensResponse {
        val parsed =
            tokenService.parseRefreshToken(rawRefreshToken)
                ?: throw UnauthorizedException(detail = INVALID_REFRESH_TOKEN_DETAIL)

        val newRefreshToken =
            tokenService.issueRefreshToken(
                accountId = parsed.accountId,
                deviceId = parsed.deviceId,
            )
        val now = clock()
        val result =
            deviceRepository.rotateRefreshToken(
                RefreshRotationCommand(
                    accountId = parsed.accountId,
                    deviceId = parsed.deviceId,
                    newRefreshTokenHash = newRefreshToken.hash,
                    graceWindowExpiresAt = now + refreshGraceWindow,
                    now = now,
                    matchesPresentedHash = { storedHash ->
                        tokenService.matchesRefreshTokenHash(parsed.rawToken, storedHash)
                    },
                ),
            )

        return handleRotationResult(result = result, parsed = parsed, newRefreshToken = newRefreshToken)
    }

    private fun handleRotationResult(
        result: RefreshRotationResult,
        parsed: ParsedRefreshToken,
        newRefreshToken: IssuedRefreshToken,
    ): AuthTokensResponse =
        when (result) {
            is RefreshRotationResult.Rotated -> {
                val accessToken =
                    tokenService.issueAccessToken(
                        accountId = parsed.accountId,
                        deviceId = parsed.deviceId,
                    )
                AuthTokensResponse(
                    accountId = parsed.accountId.toString(),
                    deviceId = parsed.deviceId.toString(),
                    accessToken = accessToken.token,
                    refreshToken = newRefreshToken.rawToken,
                    expiresAt = accessToken.expiresAt.toString(),
                )
            }

            RefreshRotationResult.ReusedRevoked -> {
                logger.warn("Refresh token replay detected; revoked device session")
                throw UnauthorizedException(detail = REVOKED_REFRESH_TOKEN_DETAIL)
            }

            RefreshRotationResult.NotFoundOrMismatch -> {
                throw UnauthorizedException(detail = INVALID_REFRESH_TOKEN_DETAIL)
            }
        }

    suspend fun listDevices(principal: DevicePrincipal): DeviceListResponse {
        val rawDevices = deviceRepository.listForAccount(principal.accountId)
        if (rawDevices.none { it.id == principal.deviceId }) {
            throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
        }
        val devices =
            rawDevices.map { device ->
                DeviceSummaryDto(
                    id = device.id.toString(),
                    createdAt = device.createdAt.toString(),
                    lastSeenAt = device.lastSeenAt.toString(),
                    isCurrent = device.id == principal.deviceId,
                )
            }
        return DeviceListResponse(devices = devices)
    }

    suspend fun revokeDevice(
        principal: DevicePrincipal,
        targetDeviceId: UUID,
    ) {
        databaseClient.inAccountTransaction(principal.accountId) {
            deviceRepository.findById(
                scope = this,
                deviceId = principal.deviceId,
            ) ?: throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
            val deleted =
                deviceRepository.delete(
                    scope = this,
                    deviceId = targetDeviceId,
                )
            if (!deleted) {
                throw NotFoundException(detail = DEVICE_NOT_FOUND_DETAIL)
            }
        }
    }

    companion object {
        val DEFAULT_REFRESH_GRACE_WINDOW: Duration = 5.minutes
        private const val INVALID_REFRESH_TOKEN_DETAIL = "Invalid refresh token."
        private const val REVOKED_REFRESH_TOKEN_DETAIL = "Refresh token has been revoked."
        private const val SESSION_REVOKED_DETAIL = "Device session is no longer active."
        private const val DEVICE_NOT_FOUND_DETAIL = "The requested device was not found."
    }
}
