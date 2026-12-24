package com.mandrecode.tempo.backend.features.accounts.dto

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/**
 * Sanitized account metadata included in `GET /v1/account/export`.
 *
 * Never contains emails, provider subjects, tokens, or hashes.
 */
@Serializable
data class AccountExportAccountDto(
    val accountId: String,
    val createdAt: String,
    val linkedProviders: List<String>,
)

/**
 * Sanitized device entry included in `GET /v1/account/export`.
 *
 * Never contains refresh tokens or token hashes.
 */
@Serializable
data class AccountExportDeviceDto(
    val id: String,
    val createdAt: String,
    val lastSeenAt: String,
)

/**
 * `BACKUP_FORMAT.md` schema version 2 envelope carried inside `GET /v1/account/export`.
 *
 * [settings] defaults to non-null [JsonNull] so `"settings": null` is emitted verbatim even when
 * the server `Json` serializer sets `explicitNulls = false`.
 */
@Serializable
data class AccountExportBackupDto(
    val schemaVersion: Int = AccountExportResponse.BACKUP_SCHEMA_VERSION,
    val appVersion: String = AccountExportResponse.BACKEND_APP_VERSION,
    val exportedAt: String,
    val categories: List<JsonObject> = emptyList(),
    val taskSections: List<JsonObject> = emptyList(),
    val tasks: List<JsonObject> = emptyList(),
    val habits: List<JsonObject> = emptyList(),
    val habitChains: List<JsonObject> = emptyList(),
    val habitChainMembers: List<JsonObject> = emptyList(),
    val settings: JsonElement = JsonNull,
    val focusSessions: List<JsonObject> = emptyList(),
)

/**
 * Response payload for `GET /v1/account/export` (`200 OK`).
 */
@Serializable
data class AccountExportResponse(
    val exportVersion: Int = EXPORT_VERSION,
    val exportedAt: String,
    val account: AccountExportAccountDto,
    val devices: List<AccountExportDeviceDto>,
    val backup: AccountExportBackupDto,
) {
    companion object {
        const val EXPORT_VERSION = 1
        const val BACKUP_SCHEMA_VERSION = 2
        const val BACKEND_APP_VERSION = "backend"
        const val EXPORT_FILENAME = "tempo-cloud-export.json"
    }
}
