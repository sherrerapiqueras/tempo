package com.mandrecode.tempo.infrastructure.cloud

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.mandrecode.tempo.features.cloud.domain.model.CachedCloudAccountMetadata
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountMetadataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Instant

@Serializable
private data class CachedCloudDeviceDto(
    val id: String,
    val createdAtEpochMillis: Long,
    val lastSeenAtEpochMillis: Long,
    val isCurrent: Boolean,
)

@Serializable
private data class CachedCloudAccountMetadataDto(
    val accountId: String,
    val devices: List<CachedCloudDeviceDto> = emptyList(),
    val linkedProviders: List<String> = emptyList(),
    val devicesUpdatedAtEpochMillis: Long? = null,
    val summaryUpdatedAtEpochMillis: Long? = null,
)

/**
 * Backup-excluded [SharedPreferences]-backed implementation of [CloudAccountMetadataStore] (#696).
 *
 * Fails closed (clears and returns `null`) on malformed JSON or `accountId` mismatch.
 */
@Singleton
class SharedPrefsCloudAccountMetadataStore internal constructor(
    private val prefsProvider: () -> SharedPreferences,
) : CloudAccountMetadataStore {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        prefsProvider = { context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE) },
    )

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }

    override fun read(accountId: String): CachedCloudAccountMetadata? =
        synchronized(lock) {
            val dto = readRawDtoLocked() ?: return@synchronized null
            if (dto.accountId != accountId) {
                clearLocked()
                return@synchronized null
            }
            dto.toDomain()
        }

    override fun saveDevices(
        accountId: String,
        devices: List<CloudDevice>,
        updatedAt: Instant,
    ) {
        synchronized(lock) {
            val existing = readRawDtoLocked()?.takeIf { it.accountId == accountId }
            val updated =
                CachedCloudAccountMetadataDto(
                    accountId = accountId,
                    devices = devices.map { it.toDto() },
                    linkedProviders = existing?.linkedProviders.orEmpty(),
                    devicesUpdatedAtEpochMillis = updatedAt.toEpochMilliseconds(),
                    summaryUpdatedAtEpochMillis = existing?.summaryUpdatedAtEpochMillis,
                )
            writeRawDtoLocked(updated)
        }
    }

    override fun saveLinkedProviders(
        accountId: String,
        linkedProviders: List<IdentityProvider>,
        updatedAt: Instant,
    ) {
        synchronized(lock) {
            val existing = readRawDtoLocked()?.takeIf { it.accountId == accountId }
            val updated =
                CachedCloudAccountMetadataDto(
                    accountId = accountId,
                    devices = existing?.devices.orEmpty(),
                    linkedProviders = linkedProviders.map { it.name },
                    devicesUpdatedAtEpochMillis = existing?.devicesUpdatedAtEpochMillis,
                    summaryUpdatedAtEpochMillis = updatedAt.toEpochMilliseconds(),
                )
            writeRawDtoLocked(updated)
        }
    }

    override fun clear() {
        synchronized(lock) {
            clearLocked()
        }
    }

    private fun readRawDtoLocked(): CachedCloudAccountMetadataDto? {
        val raw = prefsProvider().getString(KEY_METADATA_JSON, null) ?: return null
        return try {
            json.decodeFromString<CachedCloudAccountMetadataDto>(raw)
        } catch (_: SerializationException) {
            clearLocked()
            null
        } catch (_: IllegalArgumentException) {
            clearLocked()
            null
        }
    }

    private fun writeRawDtoLocked(dto: CachedCloudAccountMetadataDto) {
        val encoded = json.encodeToString(CachedCloudAccountMetadataDto.serializer(), dto)
        prefsProvider().edit {
            putString(KEY_METADATA_JSON, encoded)
        }
    }

    private fun clearLocked() {
        prefsProvider().edit {
            remove(KEY_METADATA_JSON)
        }
    }

    companion object {
        const val PREFS_FILE = "tempo_cloud_metadata_prefs"
        internal const val KEY_METADATA_JSON = "cached_metadata_json"
    }
}

private fun CloudDevice.toDto(): CachedCloudDeviceDto =
    CachedCloudDeviceDto(
        id = id,
        createdAtEpochMillis = createdAt.toEpochMilliseconds(),
        lastSeenAtEpochMillis = lastSeenAt.toEpochMilliseconds(),
        isCurrent = isCurrent,
    )

private fun CachedCloudAccountMetadataDto.toDomain(): CachedCloudAccountMetadata =
    CachedCloudAccountMetadata(
        accountId = accountId,
        devices =
            devices.map { dto ->
                CloudDevice(
                    id = dto.id,
                    createdAt = Instant.fromEpochMilliseconds(dto.createdAtEpochMillis),
                    lastSeenAt = Instant.fromEpochMilliseconds(dto.lastSeenAtEpochMillis),
                    isCurrent = dto.isCurrent,
                )
            },
        linkedProviders =
            linkedProviders.mapNotNull { name ->
                IdentityProvider.entries.firstOrNull { it.name == name }
            },
        devicesUpdatedAt = devicesUpdatedAtEpochMillis?.let(Instant::fromEpochMilliseconds),
        summaryUpdatedAt = summaryUpdatedAtEpochMillis?.let(Instant::fromEpochMilliseconds),
    )
