package com.mandrecode.tempo.features.cloud.domain.usecase

import com.mandrecode.tempo.features.cloud.domain.model.CloudActivitySnapshot
import com.mandrecode.tempo.features.cloud.domain.repository.CloudActivityLogStore
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** Observes persisted, sanitized cloud network activity and internal app logs (#697). */
class ObserveCloudActivityUseCase
    @Inject
    constructor(
        private val store: CloudActivityLogStore,
    ) {
        operator fun invoke(): StateFlow<CloudActivitySnapshot> = store.activity
    }
