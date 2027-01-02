package com.mandrecode.tempo.features.sharing.domain

import com.mandrecode.tempo.features.sharing.domain.model.CategoryInviteDefaults
import java.net.URI
import java.net.URISyntaxException

/**
 * Pure-Kotlin parser for fragment-based category invite deep links (`#299`).
 *
 * Accepts:
 * - `tempo://invite#<token>`
 * - `https://<inviteLinkHost>/invite#<token>` (and `http://` only when [allowInsecureHttp] is true)
 *
 * Rejects query-only tokens, empty fragments, mismatched hosts/paths, and malformed URIs.
 */
object InviteLinkParser {
    private const val SCHEME_TEMPO = "tempo"
    private const val SCHEME_HTTPS = "https"
    private const val SCHEME_HTTP = "http"
    private const val INVITE_HOST = "invite"
    private const val INVITE_PATH = "/invite"
    private const val INVITE_PATH_TRAILING = "/invite/"

    private val TOKEN_REGEX =
        Regex(
            "^[A-Za-z0-9_-]{${CategoryInviteDefaults.MIN_TOKEN_LENGTH},${CategoryInviteDefaults.MAX_TOKEN_LENGTH}}$",
        )

    fun parseToken(
        rawUri: String,
        inviteLinkHost: String,
        allowInsecureHttp: Boolean = false,
    ): String? {
        val uri = parseUriOrNull(rawUri)
        val fragment = uri?.rawFragment
        val matches =
            uri != null &&
                fragment != null &&
                matchesInviteRoute(uri, inviteLinkHost.trim().lowercase(), allowInsecureHttp)
        return if (matches && TOKEN_REGEX.matches(fragment)) fragment else null
    }

    private fun parseUriOrNull(rawUri: String): URI? =
        try {
            URI(rawUri.trim())
        } catch (_: URISyntaxException) {
            null
        }

    private fun matchesInviteRoute(
        uri: URI,
        expectedHost: String,
        allowInsecureHttp: Boolean,
    ): Boolean {
        if (uri.rawUserInfo != null) return false
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        val path = uri.rawPath.orEmpty()
        return when (scheme) {
            SCHEME_TEMPO -> host == INVITE_HOST && (path.isEmpty() || path == "/") && uri.rawQuery == null
            SCHEME_HTTPS -> host != null && isMatchingWebInvite(host, expectedHost, path)
            SCHEME_HTTP -> allowInsecureHttp && host != null && isMatchingWebInvite(host, expectedHost, path)
            else -> false
        }
    }

    private fun isMatchingWebInvite(
        host: String,
        expectedHost: String,
        path: String,
    ): Boolean =
        expectedHost.isNotEmpty() &&
            host == expectedHost &&
            (path == INVITE_PATH || path == INVITE_PATH_TRAILING)
}
