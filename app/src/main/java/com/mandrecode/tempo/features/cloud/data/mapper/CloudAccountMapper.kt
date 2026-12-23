package com.mandrecode.tempo.features.cloud.data.mapper

import com.mandrecode.tempo.features.cloud.data.remote.AccountSummaryResponseDto
import com.mandrecode.tempo.features.cloud.data.remote.AuthTokenResponseDto
import com.mandrecode.tempo.features.cloud.data.remote.CloudDeviceDto
import com.mandrecode.tempo.features.cloud.data.remote.LinkIdentityResponseDto
import com.mandrecode.tempo.features.cloud.domain.model.AccountLinkResult
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccountSummary
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.model.LinkOutcome
import kotlin.time.Instant

/** Maps an auth token wire payload into a domain [CloudCredential]. */
fun AuthTokenResponseDto.toCredential(): CloudCredential =
    CloudCredential(
        accountId = accountId,
        deviceId = deviceId,
        accessToken = accessToken,
        refreshToken = refreshToken,
        tokenType = tokenType,
        expiresAt = Instant.parse(expiresAt),
    )

/** Maps a domain [CloudCredential] into the JSON payload stored under Keystore encryption. */
fun CloudCredential.toDto(): AuthTokenResponseDto =
    AuthTokenResponseDto(
        accountId = accountId,
        deviceId = deviceId,
        accessToken = accessToken,
        refreshToken = refreshToken,
        tokenType = tokenType,
        expiresAt = expiresAt.toString(),
    )

/** Maps a device wire payload into a domain [CloudDevice]. */
fun CloudDeviceDto.toDomain(): CloudDevice =
    CloudDevice(
        id = id,
        createdAt = Instant.parse(createdAt),
        lastSeenAt = Instant.parse(lastSeenAt),
        isCurrent = isCurrent,
    )

/** Maps an account summary wire payload into a domain [CloudAccountSummary] (#292). */
fun AccountSummaryResponseDto.toDomain(): CloudAccountSummary =
    CloudAccountSummary(
        accountId = accountId,
        createdAt = Instant.parse(createdAt),
        linkedProviders = linkedProviders.mapNotNull { IdentityProvider.fromWireName(it) },
        deviceCount = deviceCount,
    )

/**
 * Maps an account-link wire payload into a domain [AccountLinkResult] (#292).
 *
 * Returns `null` when the outcome is unknown or a token-bearing outcome (`SWITCHED`/`MERGED`)
 * is missing required credential fields.
 */
fun LinkIdentityResponseDto.toDomain(): AccountLinkResult? =
    LinkOutcome.fromWireName(outcome)?.let { parsedOutcome ->
        val providers = linkedProviders.mapNotNull { IdentityProvider.fromWireName(it) }
        val requiresTokens = parsedOutcome == LinkOutcome.SWITCHED || parsedOutcome == LinkOutcome.MERGED
        val credential = if (requiresTokens) extractCredentialOrNull() else null
        if (requiresTokens && credential == null) {
            null
        } else {
            AccountLinkResult(
                outcome = parsedOutcome,
                accountId = accountId,
                linkedProviders = providers,
                credential = credential,
            )
        }
    }

private fun LinkIdentityResponseDto.extractCredentialOrNull(): CloudCredential? =
    if (listOf(deviceId, accessToken, refreshToken, tokenType, expiresAt).all { it != null }) {
        CloudCredential(
            accountId = accountId,
            deviceId = deviceId!!,
            accessToken = accessToken!!,
            refreshToken = refreshToken!!,
            tokenType = tokenType!!,
            expiresAt = Instant.parse(expiresAt!!),
        )
    } else {
        null
    }
