package com.mandrecode.tempo.features.cloud.domain.usecase

import com.mandrecode.tempo.core.di.IoDispatcher
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Permanently deletes the current cloud account on the server (`DELETE /v1/account`, #293).
 *
 * Clears local Keystore and Block Store cloud credentials on success while leaving local Room data
 * and the Drive backup passphrase untouched. Transient failures preserve local credentials for retry.
 */
class DeleteCloudAccountUseCase
    @Inject
    constructor(
        private val repository: CloudAccountRepository,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) {
        suspend operator fun invoke(): CloudResult<Unit> =
            withContext(ioDispatcher) {
                repository.deleteAccount()
            }
    }
