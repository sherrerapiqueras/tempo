package com.mandrecode.tempo.features.cloud.data.repository

import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.AuthenticatedRequest
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAuthenticatedExecutor
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Delegates authenticated requests to [CloudAccountRepositoryImpl]'s single-flight mutex-serialized
 * refresh executor (#290, #294).
 */
@Singleton
class CloudAccountAuthenticatedExecutor
    @Inject
    constructor(
        private val repository: CloudAccountRepositoryImpl,
    ) : CloudAuthenticatedExecutor {
        override suspend fun <T> executeAuthenticated(block: AuthenticatedRequest<T>): CloudResult<T> =
            repository.sessionExecutor.executeAuthenticated(block = block)
    }
