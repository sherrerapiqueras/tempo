package com.mandrecode.tempo.features.cloud.data.mapper

import com.mandrecode.tempo.features.cloud.data.remote.AuthTokenResponseDto
import com.mandrecode.tempo.features.cloud.data.remote.CloudDeviceDto
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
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
