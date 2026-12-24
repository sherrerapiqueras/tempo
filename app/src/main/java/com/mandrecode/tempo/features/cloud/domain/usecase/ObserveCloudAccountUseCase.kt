package com.mandrecode.tempo.features.cloud.domain.usecase

import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** Observes the locally stored anonymous cloud account summary without triggering network traffic. */
class ObserveCloudAccountUseCase
    @Inject
    constructor(
        private val repository: CloudAccountRepository,
    ) {
        operator fun invoke(): StateFlow<CloudAccount?> = repository.currentAccount
    }
