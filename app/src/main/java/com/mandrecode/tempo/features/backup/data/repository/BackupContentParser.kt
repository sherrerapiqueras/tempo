package com.mandrecode.tempo.features.backup.data.repository

import com.mandrecode.tempo.core.data.local.EntityIdentitySchema
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.core.domain.model.UNSET_UID
import com.mandrecode.tempo.features.backup.data.mapper.toDomain
import com.mandrecode.tempo.features.backup.data.mapper.toEnvelope
import com.mandrecode.tempo.features.backup.data.model.BackupEncryptedEnvelopeDto
import com.mandrecode.tempo.features.backup.data.model.BackupFileDto
import com.mandrecode.tempo.features.backup.data.model.ENCRYPTION_ENVELOPE_VERSION
import com.mandrecode.tempo.features.backup.domain.model.BackupData
import com.mandrecode.tempo.features.backup.domain.model.ImportOutcome
import com.mandrecode.tempo.features.backup.domain.model.ValidationIssue
import com.mandrecode.tempo.features.backup.domain.util.BackupPayloadValidator
import com.mandrecode.tempo.infrastructure.security.BackupEncryptionService
import com.mandrecode.tempo.infrastructure.security.DecryptResult
import com.mandrecode.tempo.infrastructure.security.EncryptedEnvelope
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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

private val BACKUP_PAYLOAD_KEYS =
    setOf(
        "categories",
        "tasks",
        "habits",
        "habitChains",
        "habitChainMembers",
        "settings",
        "dailyFocusActivity",
        "taskSections",
        "focusSessions",
    )

private const val CLOUD_EXPORT_VERSION_KEY = "exportVersion"
private const val SCHEMA_VERSION_KEY = "schemaVersion"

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
): EncryptedEnvelope? = decodeEnvelopeOrNull(content, jsonFormat)?.let { toEncryptedEnvelopeOrNull(it) }

internal fun validatePlaintextBackup(
    json: String,
    jsonFormat: Json,
    validator: BackupPayloadValidator,
): PlaintextValidation {
    val root = parseJsonObjectOrNull(json, jsonFormat)
    val fileVersion = root?.let(::extractStrictSchemaVersion)
    return when {
        root == null || CLOUD_EXPORT_VERSION_KEY in root || fileVersion == null || fileVersion < 1 -> {
            PlaintextValidation.CorruptFile
        }

        fileVersion > BACKUP_SCHEMA_VERSION -> {
            PlaintextValidation.UnsupportedVersion(fileVersion, BACKUP_SCHEMA_VERSION)
        }

        BACKUP_PAYLOAD_KEYS.none { it in root } -> {
            PlaintextValidation.CorruptFile
        }

        else -> {
            decodeAndValidateData(json, fileVersion, jsonFormat, validator)
        }
    }
}

private fun decodeAndValidateData(
    json: String,
    fileVersion: Int,
    jsonFormat: Json,
    validator: BackupPayloadValidator,
): PlaintextValidation {
    val decoded = decodeData(json, jsonFormat)
    return if (decoded == null) {
        PlaintextValidation.CorruptFile
    } else {
        val data = if (fileVersion == 1) decoded.withLegacyInboxIdentity() else decoded
        when (val result = validator.validate(data)) {
            is BackupPayloadValidator.Result.Invalid -> PlaintextValidation.ValidationFailed(result.issues)
            is BackupPayloadValidator.Result.Valid -> PlaintextValidation.Valid(result.sanitized)
        }
    }
}

private fun parseJsonObjectOrNull(
    json: String,
    jsonFormat: Json,
): JsonObject? =
    try {
        jsonFormat.parseToJsonElement(json) as? JsonObject
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

private fun extractStrictSchemaVersion(root: JsonObject): Int? {
    val primitive = root[SCHEMA_VERSION_KEY] as? JsonPrimitive
    return primitive
        ?.takeIf { !it.isString }
        ?.let { prim -> prim.content.toIntOrNull()?.takeIf { it == prim.intOrNull } }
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

private fun decodeData(
    json: String,
    jsonFormat: Json,
): BackupData? =
    try {
        jsonFormat.decodeFromString<BackupFileDto>(json).toDomain()
    } catch (_: SerializationException) {
        null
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
