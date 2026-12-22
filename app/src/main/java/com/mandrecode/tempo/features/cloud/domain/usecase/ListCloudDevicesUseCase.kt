package com.mandrecode.tempo.features.cloud.domain.usecase

import com.mandrecode.tempo.core.di.IoDispatcher
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Fetches the devices registered under the current anonymous cloud account. */
class ListCloudDevicesUseCase
    @Inject
    constructor(
        private val repository: CloudAccountRepository,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) {
        suspend operator fun invoke(): CloudResult<List<CloudDevice>> =
            withContext(ioDispatcher) {
                repository.listDevices()
            }
    }
