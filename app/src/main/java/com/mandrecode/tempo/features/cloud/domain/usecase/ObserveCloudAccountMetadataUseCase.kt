package com.mandrecode.tempo.features.cloud.domain.usecase

import com.mandrecode.tempo.features.cloud.domain.model.CachedCloudAccountMetadata
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** Observes cached non-secret cloud account metadata bound to the active account (#696). */
class ObserveCloudAccountMetadataUseCase
    @Inject
    constructor(
        private val repository: CloudAccountRepository,
    ) {
        operator fun invoke(): StateFlow<CachedCloudAccountMetadata?> = repository.cachedMetadata
    }
