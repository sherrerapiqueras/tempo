package com.mandrecode.tempo.features.cloud.presentation

import java.net.URI
import java.util.Locale

/**
 * Classifies whether a URL targets a local-network address covered by Android 17's
 * `ACCESS_LOCAL_NETWORK` permission (RFC 1918, link-local, IPv6 ULA/link-local, or `.local`).
 * Loopback (`localhost`, `127.0.0.1`, `::1`) and public hosts return `false`.
 */
internal object LocalNetworkHostChecker {
    private const val LOCAL_DOMAIN_SUFFIX = ".local"
    private const val IPV4_OCTET_COUNT = 4
    private const val MAX_IPV4_OCTET = 255
    private const val PRIVATE_10_PREFIX = 10
    private const val PRIVATE_172_PREFIX = 172
    private const val PRIVATE_172_MIN_SECOND = 16
    private const val PRIVATE_172_MAX_SECOND = 31
    private const val PRIVATE_192_PREFIX = 192
    private const val PRIVATE_192_SECOND = 168
    private const val LINK_LOCAL_169_PREFIX = 169
    private const val LINK_LOCAL_169_SECOND = 254
    private const val IPV6_ULA_MIN = 0xFC00
    private const val IPV6_ULA_MAX = 0xFDFF
    private const val IPV6_LINK_LOCAL_MIN = 0xFE80
    private const val IPV6_LINK_LOCAL_MAX = 0xFEBF
    private const val HEX_RADIX = 16

    fun isLocalNetworkUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val rawHost = parseHost(trimmed) ?: return false
        val host =
            rawHost
                .removePrefix("[")
                .removeSuffix("]")
                .substringBefore('%')
                .lowercase(Locale.ROOT)
        if (host.isEmpty()) return false
        if (host.endsWith(LOCAL_DOMAIN_SUFFIX) && host.length > LOCAL_DOMAIN_SUFFIX.length) {
            return true
        }
        return if (host.contains(':')) {
            isLocalIpv6(host)
        } else {
            isLocalIpv4(host)
        }
    }

    private fun parseHost(url: String): String? = runCatching { URI(url).host }.getOrNull()

    private fun isLocalIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != IPV4_OCTET_COUNT) return false
        val octets =
            parts.map { part ->
                part.toIntOrNull()?.takeIf { it in 0..MAX_IPV4_OCTET } ?: return false
            }
        val first = octets[0]
        val second = octets[1]
        return when (first) {
            PRIVATE_10_PREFIX -> true
            PRIVATE_172_PREFIX -> second in PRIVATE_172_MIN_SECOND..PRIVATE_172_MAX_SECOND
            PRIVATE_192_PREFIX -> second == PRIVATE_192_SECOND
            LINK_LOCAL_169_PREFIX -> second == LINK_LOCAL_169_SECOND
            else -> false
        }
    }

    private fun isLocalIpv6(host: String): Boolean {
        val firstHextet = host.substringBefore(':').ifEmpty { return false }
        val value = firstHextet.toIntOrNull(HEX_RADIX) ?: return false
        return value in IPV6_ULA_MIN..IPV6_ULA_MAX ||
            value in IPV6_LINK_LOCAL_MIN..IPV6_LINK_LOCAL_MAX
    }
}
