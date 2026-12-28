package com.mandrecode.tempo.features.backup.data.repository

import com.mandrecode.tempo.core.data.local.EntityIdentitySchema
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.core.domain.model.UNSET_UID
import com.mandrecode.tempo.features.backup.data.mapper.toDomain
import com.mandrecode.tempo.features.backup.data.mapper.toEnvelope
import com.mandrecode.tempo.features.backup.data.model.BackupEncryptedEnvelopeDto
import com.mandrecode.tempo.features.backup.data.model.BackupFileDto
import com.mandrecode.tempo.features.backup.data.model.CategoryBackupDto
import com.mandrecode.tempo.features.backup.data.model.ChainMemberBackupDto
import com.mandrecode.tempo.features.backup.data.model.DailyFocusActivityBackupDto
import com.mandrecode.tempo.features.backup.data.model.ENCRYPTION_ENVELOPE_VERSION
import com.mandrecode.tempo.features.backup.data.model.FocusSessionBackupDto
import com.mandrecode.tempo.features.backup.data.model.HabitBackupDto
import com.mandrecode.tempo.features.backup.data.model.HabitChainBackupDto
import com.mandrecode.tempo.features.backup.data.model.SettingsBackupDto
import com.mandrecode.tempo.features.backup.data.model.TaskBackupDto
import com.mandrecode.tempo.features.backup.data.model.TaskSectionBackupDto
import com.mandrecode.tempo.features.backup.domain.model.BackupData
import com.mandrecode.tempo.features.backup.domain.model.ImportOutcome
import com.mandrecode.tempo.features.backup.domain.model.ValidationIssue
import com.mandrecode.tempo.features.backup.domain.util.BackupPayloadValidator
import com.mandrecode.tempo.infrastructure.security.BackupEncryptionService
import com.mandrecode.tempo.infrastructure.security.DecryptResult
import com.mandrecode.tempo.infrastructure.security.EncryptedEnvelope
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

internal sealed interface PlaintextResolution {
    data class Ready(
        val json: String,
    ) : PlaintextResolution

    data class Failed(
        val outcome: ImportOutcome,
    ) : PlaintextResolution
}

internal sealed interface PlaintextValidation {
    data class Valid(
        val sanitized: BackupData,
    ) : PlaintextValidation

    data class UnsupportedVersion(
        val fileVersion: Int,
        val maxSupported: Int,
    ) : PlaintextValidation

    data class ValidationFailed(
        val issues: List<ValidationIssue>,
    ) : PlaintextValidation

    data object CorruptFile : PlaintextValidation
}

private const val ENCRYPTION_VERSION_MARKER = "\"encryptionVersion\""
private val UNSET_EXPORT_VERSION: JsonElement = JsonPrimitive("__unset_export_version__")

@Serializable
private data class BackupHeaderProbeDto(
    val schemaVersion: JsonElement,
    val exportVersion: JsonElement = UNSET_EXPORT_VERSION,
)

@Serializable
private data class BackupImportDto(
    val schemaVersion: JsonElement,
    val appVersion: String = "",
    val exportedAt: String = "",
    val categories: List<CategoryBackupDto>? = null,
    val tasks: List<TaskBackupDto>? = null,
    val habits: List<HabitBackupDto>? = null,
    val habitChains: List<HabitChainBackupDto>? = null,
    val habitChainMembers: List<ChainMemberBackupDto>? = null,
    val settings: SettingsBackupDto? = null,
    val dailyFocusActivity: List<DailyFocusActivityBackupDto>? = null,
    val taskSections: List<TaskSectionBackupDto>? = null,
    val focusSessions: List<FocusSessionBackupDto>? = null,
    val exportVersion: JsonElement = UNSET_EXPORT_VERSION,
) {
    fun hasPayload(): Boolean =
        categories != null ||
            tasks != null ||
            habits != null ||
            habitChains != null ||
            habitChainMembers != null ||
            settings != null ||
            dailyFocusActivity != null ||
            taskSections != null ||
            focusSessions != null

    fun toFileDto(fileVersion: Int): BackupFileDto =
        BackupFileDto(
            schemaVersion = fileVersion,
            appVersion = appVersion,
            exportedAt = exportedAt,
            categories = categories.orEmpty(),
            tasks = tasks.orEmpty(),
            habits = habits.orEmpty(),
            habitChains = habitChains.orEmpty(),
            habitChainMembers = habitChainMembers.orEmpty(),
            settings = settings,
            dailyFocusActivity = dailyFocusActivity.orEmpty(),
            taskSections = taskSections.orEmpty(),
            focusSessions = focusSessions.orEmpty(),
        )
}

/**
 * Resolves a picked file down to plaintext backup JSON: decrypts legacy encrypted `.tempo`
 * envelopes when present, and passes plaintext JSON directly to strict validation.
 */
internal fun resolvePlaintext(
    content: String,
    passphrase: CharArray?,
    jsonFormat: Json,
    encryptionService: BackupEncryptionService,
): PlaintextResolution {
    val envelope = decodeValidEncryptedEnvelope(content, jsonFormat)
    return when {
        envelope == null -> {
            PlaintextResolution.Ready(content)
        }

        passphrase == null -> {
            PlaintextResolution.Failed(ImportOutcome.CorruptFile)
        }

        else -> {
            when (val decrypted = encryptionService.decrypt(envelope, passphrase)) {
                is DecryptResult.Success -> PlaintextResolution.Ready(decrypted.plaintext)
                DecryptResult.WrongPassphrase -> PlaintextResolution.Failed(ImportOutcome.WrongPassphrase)
                DecryptResult.Corrupt -> PlaintextResolution.Failed(ImportOutcome.CorruptFile)
            }
        }
    }
}

internal fun decodeValidEncryptedEnvelope(
    content: String,
    jsonFormat: Json,
): EncryptedEnvelope? {
    if (!content.contains(ENCRYPTION_VERSION_MARKER)) return null
    return decodeEnvelopeOrNull(content, jsonFormat)?.let { toEncryptedEnvelopeOrNull(it) }
}

internal fun validatePlaintextBackup(
    json: String,
    jsonFormat: Json,
    validator: BackupPayloadValidator,
): PlaintextValidation =
    try {
        classifyImportDto(jsonFormat.decodeFromString<BackupImportDto>(json), validator)
    } catch (_: SerializationException) {
        probeUnsupportedVersionOrCorrupt(json, jsonFormat)
    } catch (_: IllegalArgumentException) {
        PlaintextValidation.CorruptFile
    }

private fun classifyImportDto(
    importDto: BackupImportDto,
    validator: BackupPayloadValidator,
): PlaintextValidation {
    val fileVersion = extractStrictSchemaVersion(importDto.schemaVersion)
    return when {
        importDto.exportVersion !== UNSET_EXPORT_VERSION || fileVersion == null || fileVersion < 1 -> {
            PlaintextValidation.CorruptFile
        }

        fileVersion > BACKUP_SCHEMA_VERSION -> {
            PlaintextValidation.UnsupportedVersion(fileVersion, BACKUP_SCHEMA_VERSION)
        }

        !importDto.hasPayload() -> {
            PlaintextValidation.CorruptFile
        }

        else -> {
            validateDecodedData(importDto, fileVersion, validator)
        }
    }
}

private fun probeUnsupportedVersionOrCorrupt(
    json: String,
    jsonFormat: Json,
): PlaintextValidation {
    val probe =
        try {
            jsonFormat.decodeFromString<BackupHeaderProbeDto>(json)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    val probeVersion =
        probe
            ?.takeIf { it.exportVersion === UNSET_EXPORT_VERSION }
            ?.let { extractStrictSchemaVersion(it.schemaVersion) }
    return if (probeVersion != null && probeVersion > BACKUP_SCHEMA_VERSION) {
        PlaintextValidation.UnsupportedVersion(probeVersion, BACKUP_SCHEMA_VERSION)
    } else {
        PlaintextValidation.CorruptFile
    }
}

private fun extractStrictSchemaVersion(element: JsonElement): Int? =
    (element as? JsonPrimitive)
        ?.takeIf { !it.isString }
        ?.let { prim -> prim.content.toIntOrNull()?.takeIf { it == prim.intOrNull } }

private fun validateDecodedData(
    importDto: BackupImportDto,
    fileVersion: Int,
    validator: BackupPayloadValidator,
): PlaintextValidation {
    val decoded =
        try {
            importDto.toFileDto(fileVersion).toDomain()
        } catch (_: IllegalArgumentException) {
            return PlaintextValidation.CorruptFile
        }
    val data = if (fileVersion == 1) decoded.withLegacyInboxIdentity() else decoded
    return when (val result = validator.validate(data)) {
        is BackupPayloadValidator.Result.Invalid -> PlaintextValidation.ValidationFailed(result.issues)
        is BackupPayloadValidator.Result.Valid -> PlaintextValidation.Valid(result.sanitized)
    }
}

private fun decodeEnvelopeOrNull(
    content: String,
    jsonFormat: Json,
): BackupEncryptedEnvelopeDto? =
    try {
        jsonFormat
            .decodeFromString<BackupEncryptedEnvelopeDto>(content)
            .takeIf { it.encryptionVersion == ENCRYPTION_ENVELOPE_VERSION }
    } catch (_: SerializationException) {
        null
    }

private fun toEncryptedEnvelopeOrNull(dto: BackupEncryptedEnvelopeDto): EncryptedEnvelope? =
    try {
        dto.toEnvelope()
    } catch (_: IllegalArgumentException) {
        null
    }

private fun BackupData.withLegacyInboxIdentity(): BackupData =
    copy(
        categories =
            categories.map {
                val isLegacyInbox = it.id == EntityIdentitySchema.LEGACY_INBOX_ID && it.uid == UNSET_UID
                if (isLegacyInbox) it.copy(uid = DEFAULT_INBOX_UID) else it
            },
    )
