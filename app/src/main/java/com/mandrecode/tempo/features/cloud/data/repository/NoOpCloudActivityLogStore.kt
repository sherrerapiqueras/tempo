package com.mandrecode.tempo.features.cloud.data.repository

import com.mandrecode.tempo.features.cloud.domain.model.CloudActivitySnapshot
import com.mandrecode.tempo.features.cloud.domain.model.CloudLogLevel
import com.mandrecode.tempo.features.cloud.domain.model.CloudNetworkActivityEntry
import com.mandrecode.tempo.features.cloud.domain.repository.CloudActivityLogStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** No-op [CloudActivityLogStore] default for internal test constructors (#697). */
internal class NoOpCloudActivityLogStore : CloudActivityLogStore {
    private val empty = MutableStateFlow(CloudActivitySnapshot())
    override val activity: StateFlow<CloudActivitySnapshot> = empty.asStateFlow()

    override fun recordNetworkActivity(entry: CloudNetworkActivityEntry) = Unit

    override fun recordAppLog(
        level: CloudLogLevel,
        tag: String,
        message: String,
    ) = Unit

    override fun clear() = Unit
}
