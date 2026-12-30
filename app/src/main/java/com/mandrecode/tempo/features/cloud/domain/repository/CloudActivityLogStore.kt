package com.mandrecode.tempo.features.cloud.domain.repository

import com.mandrecode.tempo.features.cloud.domain.model.CloudActivitySnapshot
import com.mandrecode.tempo.features.cloud.domain.model.CloudAppLogEntry
import com.mandrecode.tempo.features.cloud.domain.model.CloudLogLevel
import com.mandrecode.tempo.features.cloud.domain.model.CloudNetworkActivityEntry
import kotlinx.coroutines.flow.StateFlow

/**
 * Backup-excluded ring-buffer store for sanitized Tempo network activity and app logs (#697).
 */
interface CloudActivityLogStore {
    /** Latest persisted entries ordered newest-first. */
    val activity: StateFlow<CloudActivitySnapshot>

    /** Records a sanitized HTTP activity entry, evicting the oldest when over [MAX_NETWORK_ENTRIES]. */
    fun recordNetworkActivity(entry: CloudNetworkActivityEntry)

    /** Records a sanitized internal Tempo log event, evicting the oldest when over [MAX_APP_LOG_ENTRIES]. */
    fun recordAppLog(
        level: CloudLogLevel,
        tag: String,
        message: String,
    )

    /** Unconditionally wipes all stored network activity and app log entries. */
    fun clear()

    companion object {
        const val MAX_NETWORK_ENTRIES = 200
        const val MAX_APP_LOG_ENTRIES = 300
    }
}

/** Optional read helper for tests that assert recorded [CloudAppLogEntry] items directly. */
fun CloudActivityLogStore.allEntriesCount(): Int = activity.value.networkEntries.size + activity.value.appLogs.size
