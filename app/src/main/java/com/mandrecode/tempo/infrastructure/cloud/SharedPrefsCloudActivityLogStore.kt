package com.mandrecode.tempo.infrastructure.cloud

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.mandrecode.tempo.features.cloud.domain.model.CloudActivityDirection
import com.mandrecode.tempo.features.cloud.domain.model.CloudActivitySnapshot
import com.mandrecode.tempo.features.cloud.domain.model.CloudAppLogEntry
import com.mandrecode.tempo.features.cloud.domain.model.CloudLogLevel
import com.mandrecode.tempo.features.cloud.domain.model.CloudLogSanitizer
import com.mandrecode.tempo.features.cloud.domain.model.CloudNetworkActivityEntry
import com.mandrecode.tempo.features.cloud.domain.model.CloudOperationType
import com.mandrecode.tempo.features.cloud.domain.model.CloudRequestOutcome
import com.mandrecode.tempo.features.cloud.domain.repository.CloudActivityLogStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Instant

@Serializable
private data class NetworkActivityDto(
    val id: String,
    val timestampEpochMillis: Long,
    val operation: String,
    val direction: String,
    val method: String,
    val sanitizedPath: String,
    val statusCode: Int? = null,
    val outcome: String,
    val durationMs: Long,
    val requestBytes: Long? = null,
    val responseBytes: Long? = null,
    val correlationId: String? = null,
    val errorSummary: String? = null,
)

@Serializable
private data class AppLogDto(
    val id: String,
    val timestampEpochMillis: Long,
    val level: String,
    val tag: String,
    val message: String,
)

@Serializable
private data class ActivityStoreDto(
    val networkEntries: List<NetworkActivityDto> = emptyList(),
    val appLogs: List<AppLogDto> = emptyList(),
)

/**
 * Backup-excluded [SharedPreferences] ring-buffer implementation of [CloudActivityLogStore] (#697).
 *
 * Applies [CloudLogSanitizer] strictly at ingestion before persisting, enforces FIFO bounds
 * (`200` network + `300` app entries), exposes entries newest-first, and fails closed on corrupt
 * JSON.
 */
@Singleton
class SharedPrefsCloudActivityLogStore internal constructor(
    private val prefsProvider: () -> SharedPreferences,
    private val clock: Clock = Clock.System,
    private val maxNetworkEntries: Int = CloudActivityLogStore.MAX_NETWORK_ENTRIES,
    private val maxAppLogEntries: Int = CloudActivityLogStore.MAX_APP_LOG_ENTRIES,
) : CloudActivityLogStore {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        prefsProvider = { context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE) },
        clock = Clock.System,
    )

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }

    private val _activity = MutableStateFlow(readSnapshotSafe())
    override val activity: StateFlow<CloudActivitySnapshot> = _activity.asStateFlow()

    override fun recordNetworkActivity(entry: CloudNetworkActivityEntry) {
        synchronized(lock) {
            val sanitizedPath = CloudLogSanitizer.sanitizePath(entry.sanitizedPath)
            val sanitizedMethod = CloudLogSanitizer.sanitizeMethod(entry.method)
            val (op, dir) = CloudLogSanitizer.classifyOperation(sanitizedMethod, sanitizedPath)
            val sanitized =
                NetworkActivityDto(
                    id = entry.id.ifBlank { UUID.randomUUID().toString() },
                    timestampEpochMillis = entry.timestamp.toEpochMilliseconds(),
                    operation = op.name,
                    direction = dir.name,
                    method = sanitizedMethod,
                    sanitizedPath = sanitizedPath,
                    statusCode = entry.statusCode,
                    outcome = CloudLogSanitizer.classifyOutcome(entry.statusCode).name,
                    durationMs = entry.durationMs.coerceAtLeast(0L),
                    requestBytes = entry.requestBytes?.takeIf { it >= 0L },
                    responseBytes = entry.responseBytes?.takeIf { it >= 0L },
                    correlationId = CloudLogSanitizer.sanitizeCorrelationId(entry.correlationId),
                    errorSummary = entry.errorSummary?.let(CloudLogSanitizer::sanitizeLogMessage)?.ifEmpty { null },
                )
            val current = readDtoLocked()
            val updatedNetwork = (listOf(sanitized) + current.networkEntries).take(maxNetworkEntries)
            val next = current.copy(networkEntries = updatedNetwork)
            writeDtoLocked(next)
            _activity.value = next.toDomain()
        }
    }

    override fun recordAppLog(
        level: CloudLogLevel,
        tag: String,
        message: String,
    ) {
        synchronized(lock) {
            val sanitizedMessage = CloudLogSanitizer.sanitizeLogMessage(message)
            if (sanitizedMessage.isEmpty()) return@synchronized
            val sanitized =
                AppLogDto(
                    id = UUID.randomUUID().toString(),
                    timestampEpochMillis = clock.now().toEpochMilliseconds(),
                    level = level.name,
                    tag = CloudLogSanitizer.sanitizeTag(tag),
                    message = sanitizedMessage,
                )
            val current = readDtoLocked()
            val updatedLogs = (listOf(sanitized) + current.appLogs).take(maxAppLogEntries)
            val next = current.copy(appLogs = updatedLogs)
            writeDtoLocked(next)
            _activity.value = next.toDomain()
        }
    }

    override fun clear() {
        synchronized(lock) {
            prefsProvider().edit { remove(KEY_ACTIVITY_JSON) }
            _activity.value = CloudActivitySnapshot()
        }
    }

    private fun readSnapshotSafe(): CloudActivitySnapshot = synchronized(lock) { readDtoLocked().toDomain() }

    private fun readDtoLocked(): ActivityStoreDto {
        val raw = prefsProvider().getString(KEY_ACTIVITY_JSON, null) ?: return ActivityStoreDto()
        return try {
            json.decodeFromString<ActivityStoreDto>(raw)
        } catch (_: SerializationException) {
            prefsProvider().edit { remove(KEY_ACTIVITY_JSON) }
            ActivityStoreDto()
        } catch (_: IllegalArgumentException) {
            prefsProvider().edit { remove(KEY_ACTIVITY_JSON) }
            ActivityStoreDto()
        }
    }

    private fun writeDtoLocked(dto: ActivityStoreDto) {
        val encoded = json.encodeToString(ActivityStoreDto.serializer(), dto)
        prefsProvider().edit { putString(KEY_ACTIVITY_JSON, encoded) }
    }

    companion object {
        const val PREFS_FILE = "tempo_cloud_activity_log_prefs"
        internal const val KEY_ACTIVITY_JSON = "activity_log_json"
    }
}

private fun ActivityStoreDto.toDomain(): CloudActivitySnapshot =
    CloudActivitySnapshot(
        networkEntries = networkEntries.mapNotNull { it.toDomainOrNull() }.toImmutableList(),
        appLogs = appLogs.mapNotNull { it.toDomainOrNull() }.toImmutableList(),
    )

private fun NetworkActivityDto.toDomainOrNull(): CloudNetworkActivityEntry? {
    val op = CloudOperationType.entries.firstOrNull { it.name == operation } ?: CloudOperationType.OTHER
    val dir =
        CloudActivityDirection.entries.firstOrNull { it.name == direction }
            ?: CloudActivityDirection.OUTBOUND
    val outcomeEnum =
        CloudRequestOutcome.entries.firstOrNull { it.name == outcome }
            ?: CloudRequestOutcome.NETWORK_ERROR
    return CloudNetworkActivityEntry(
        id = id,
        timestamp = Instant.fromEpochMilliseconds(timestampEpochMillis),
        operation = op,
        direction = dir,
        method = method,
        sanitizedPath = sanitizedPath,
        statusCode = statusCode,
        outcome = outcomeEnum,
        durationMs = durationMs,
        requestBytes = requestBytes,
        responseBytes = responseBytes,
        correlationId = correlationId,
        errorSummary = errorSummary,
    )
}

private fun AppLogDto.toDomainOrNull(): CloudAppLogEntry? {
    val levelEnum = CloudLogLevel.entries.firstOrNull { it.name == level } ?: CloudLogLevel.INFO
    return CloudAppLogEntry(
        id = id,
        timestamp = Instant.fromEpochMilliseconds(timestampEpochMillis),
        level = levelEnum,
        tag = tag,
        message = message,
    )
}
