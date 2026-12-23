package com.mandrecode.tempo.features.cloud.domain.model

import kotlin.time.Instant

/**
 * Optional external OIDC identity providers supported for cloud account linking (#292).
 */
enum class IdentityProvider(
    val wireName: String,
) {
    GOOGLE("google"),
    APPLE("apple"),
    ;

    companion object {
        fun fromWireName(value: String): IdentityProvider? =
            entries.firstOrNull {
                it.wireName.equals(value.trim(), ignoreCase = true)
            }
    }
}

/**
 * Privacy-preserving summary of the current cloud account returned by `GET /v1/account` (#292).
 *
 * Never contains tokens, hashes, emails, or personal profile metadata.
 */
data class CloudAccountSummary(
    val accountId: String,
    val createdAt: Instant,
    val linkedProviders: List<IdentityProvider>,
    val deviceCount: Int,
) {
    override fun toString(): String =
        "CloudAccountSummary(accountId=[REDACTED], createdAt=$createdAt, " +
            "linkedProviders=$linkedProviders, deviceCount=$deviceCount)"
}

/**
 * Domain outcome returned by `POST /v1/account/link` (#292).
 */
enum class LinkOutcome {
    LINKED,
    ALREADY_LINKED,
    SWITCHED,
    MERGED,
    MERGE_REQUIRED,
    ;

    companion object {
        fun fromWireName(value: String): LinkOutcome? =
            entries.firstOrNull {
                it.name.equals(value.trim(), ignoreCase = true)
            }
    }
}

/**
 * Parsed result of an account-link attempt (#292).
 *
 * [credential] is present only for [LinkOutcome.SWITCHED] and [LinkOutcome.MERGED].
 */
data class AccountLinkResult(
    val outcome: LinkOutcome,
    val accountId: String? = null,
    val linkedProviders: List<IdentityProvider> = emptyList(),
    val credential: CloudCredential? = null,
) {
    override fun toString(): String =
        "AccountLinkResult(outcome=$outcome, accountId=${accountId?.let { "[REDACTED]" }}, " +
            "linkedProviders=$linkedProviders, credential=$credential)"
}

/**
 * Verified Google ID token returned by the platform credential prompt (#292).
 *
 * [displayLabel] is strictly device-local and MUST never be sent to the Tempo backend or logged.
 * [rawNonce] binds the ID token to this sign-in/link attempt via its SHA-256 hex digest and MUST never be logged.
 */
data class GoogleIdTokenCredential(
    val idToken: String,
    val displayLabel: String? = null,
    val rawNonce: String? = null,
) {
    override fun toString(): String =
        "GoogleIdTokenCredential(" +
            "idToken=[REDACTED], rawNonce=${rawNonce?.let { "[REDACTED]" }}, " +
            "hasDisplayLabel=${!displayLabel.isNullOrBlank()})"
}

/**
 * Outcome of asking the platform credential manager for a Google ID token (#292).
 */
sealed interface GoogleSignInResult {
    data class Success(
        val credential: GoogleIdTokenCredential,
    ) : GoogleSignInResult

    data object Cancelled : GoogleSignInResult

    data object NoCredential : GoogleSignInResult

    data object NotConfigured : GoogleSignInResult

    data object Failed : GoogleSignInResult
}

/**
 * Reason the UI requested a Google ID token from Credential Manager (#292).
 */
enum class GoogleSignInPurpose {
    LINK,
    SIGN_IN,
}
