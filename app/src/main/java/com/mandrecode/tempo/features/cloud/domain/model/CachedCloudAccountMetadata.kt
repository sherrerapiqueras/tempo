package com.mandrecode.tempo.features.cloud.domain.model

import kotlin.time.Instant

/**
 * Non-secret, device-local cached snapshot of cloud account metadata bound to [accountId] (#696).
 *
 * Allows Tempo account settings and Connected devices to render immediately while offline or
 * after a process restart, while staying strictly separate from hardware-bound credentials.
 * [toString] redacts [accountId] and device counts/IDs so cached data never leaks into logs.
 */
data class CachedCloudAccountMetadata(
    val accountId: String,
    val devices: List<CloudDevice> = emptyList(),
    val linkedProviders: List<IdentityProvider> = emptyList(),
    val devicesUpdatedAt: Instant? = null,
    val summaryUpdatedAt: Instant? = null,
) {
    override fun toString(): String =
        "CachedCloudAccountMetadata(accountId=[REDACTED], devicesCount=${devices.size}, " +
            "linkedProvidersCount=${linkedProviders.size}, devicesUpdatedAt=$devicesUpdatedAt, " +
            "summaryUpdatedAt=$summaryUpdatedAt)"
}
