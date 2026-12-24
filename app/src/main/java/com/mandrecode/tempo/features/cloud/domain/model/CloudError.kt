package com.mandrecode.tempo.features.cloud.domain.model

/**
 * Machine-readable errors produced by cloud account operations (#290).
 */
sealed class CloudError {
    /** The cloud account feature flag is off or no API base URL is configured. */
    data object Disabled : CloudError()

    /** No local cloud account credentials exist yet. */
    data object NotSignedIn : CloudError()

    /** The server rejected the refresh token or access token; local credentials were cleared. */
    data object SessionRevoked : CloudError()

    /** The requested device does not exist or does not belong to this account. */
    data object DeviceNotFound : CloudError()

    /** No Tempo cloud account is linked to the provided identity credential. */
    data object AccountNotFound : CloudError()

    /** The requested identity provider is not configured on the backend. */
    data object ProviderUnavailable : CloudError()

    /** The user cancelled the platform identity sign-in prompt. */
    data object SignInCancelled : CloudError()

    /** No matching platform identity credential is available on this device. */
    data object SignInNoCredential : CloudError()

    /** Google Sign-In is not configured in this build (`TEMPO_GOOGLE_WEB_CLIENT_ID` is empty). */
    data object SignInNotConfigured : CloudError()

    /** Platform identity sign-in failed or the identity token was rejected. */
    data object SignInFailed : CloudError()

    /** The request was rejected as malformed. */
    data object InvalidRequest : CloudError()

    /** The backend rate limit was exceeded. */
    data class RateLimited(
        val retryAfterSeconds: Long? = null,
    ) : CloudError()

    /** Unexpected HTTP error returned by the backend. */
    data class ServerError(
        val statusCode: Int,
        val code: String? = null,
    ) : CloudError()

    /** Connectivity, timeout, or transport failure. */
    data object NetworkError : CloudError()
}

/**
 * Typed outcome wrapper for cloud account operations.
 */
sealed interface CloudResult<out T> {
    data class Success<out T>(
        val data: T,
    ) : CloudResult<T>

    data class Failure(
        val error: CloudError,
    ) : CloudResult<Nothing>
}
