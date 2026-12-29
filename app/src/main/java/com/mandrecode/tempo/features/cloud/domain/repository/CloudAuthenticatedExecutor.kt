package com.mandrecode.tempo.features.cloud.domain.repository

import com.mandrecode.tempo.features.cloud.domain.model.CloudResult

typealias AuthenticatedRequest<T> = suspend (accessToken: String) -> CloudResult<T>

/**
 * Shared single-flight authenticated request executor (#294) backed by the cloud account
 * repository's mutex-serialized token refresh path (#290).
 */
interface CloudAuthenticatedExecutor {
    /**
     * Executes [block] with the current access token. If [block] returns
     * `CloudResult.Failure(CloudError.SessionRevoked)`, refreshes once under the repository's
     * single-flight mutex and retries [block] with the fresh token if refresh succeeds.
     */
    suspend fun <T> executeAuthenticated(block: AuthenticatedRequest<T>): CloudResult<T>
}
