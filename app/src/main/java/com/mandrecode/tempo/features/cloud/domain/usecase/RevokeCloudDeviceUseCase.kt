package com.mandrecode.tempo.features.cloud.domain.usecase

import com.mandrecode.tempo.core.di.IoDispatcher
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Revokes a device from the current anonymous cloud account. */
class RevokeCloudDeviceUseCase
    @Inject
    constructor(
        private val repository: CloudAccountRepository,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) {
        suspend operator fun invoke(deviceId: String): CloudResult<Unit> =
            withContext(ioDispatcher) {
                if (deviceId.isBlank()) {
                    CloudResult.Failure(CloudError.InvalidRequest)
                } else {
                    repository.revokeDevice(deviceId.trim())
                }
            }
    }
