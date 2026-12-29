package com.mandrecode.tempo.backend.features.sync.domain.service

import com.mandrecode.tempo.backend.core.http.FieldError
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

private val CANONICAL_UUID_REGEX =
    Regex("""^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$""")
private val RANK_REGEX = Regex("""^[!-~]+$""")
private val LOCAL_DATE_TIME_REGEX = Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2}(\.\d{1,9})?)?$""")
private val LOCAL_DATE_REGEX = Regex("""^\d{4}-\d{2}-\d{2}$""")

internal fun parseSyncUuid(raw: String): UUID? =
    if (!CANONICAL_UUID_REGEX.matches(raw)) {
        null
    } else {
        try {
            UUID.fromString(raw)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

internal fun asNonNullString(element: JsonElement): String? {
    val primitive = element as? JsonPrimitive
    return primitive?.takeIf { it.isString }?.content
}

internal fun readOptionalNonBlankString(
    json: JsonObject,
    key: String,
    maxLength: Int,
    errors: MutableList<FieldError>,
): String? =
    json[key]?.let { element ->
        val str = asNonNullString(element)
        when {
            str == null -> {
                errors += FieldError(key, "Must be a non-null string.")
                null
            }

            str.isBlank() || str.length > maxLength -> {
                errors += FieldError(key, "Must be non-blank and at most $maxLength characters.")
                null
            }

            else -> {
                str
            }
        }
    }

internal fun readOptionalStringAllowEmpty(
    json: JsonObject,
    key: String,
    maxLength: Int,
    errors: MutableList<FieldError>,
): String? =
    json[key]?.let { element ->
        val str = asNonNullString(element)
        when {
            str == null -> {
                errors += FieldError(key, "Must be a non-null string.")
                null
            }

            str.length > maxLength -> {
                errors += FieldError(key, "Must be at most $maxLength characters.")
                null
            }

            else -> {
                str
            }
        }
    }

internal fun readNullableString(
    json: JsonObject,
    key: String,
    maxLength: Int,
    errors: MutableList<FieldError>,
): String? =
    json[key]?.takeUnless { it is JsonNull }?.let { element ->
        val str = asNonNullString(element)
        when {
            str == null -> {
                errors += FieldError(key, "Must be a string or null.")
                null
            }

            str.length > maxLength -> {
                errors += FieldError(key, "Must be at most $maxLength characters.")
                null
            }

            else -> {
                str
            }
        }
    }

internal fun readOptionalRank(
    json: JsonObject,
    errors: MutableList<FieldError>,
): String? =
    json["rank"]?.let { element ->
        val str = asNonNullString(element)
        if (str != null && str.length in 1..SyncConstants.MAX_RANK_LENGTH && RANK_REGEX.matches(str)) {
            str
        } else {
            errors += FieldError("rank", "Must be 1..${SyncConstants.MAX_RANK_LENGTH} printable ASCII chars.")
            null
        }
    }

internal fun readNullableLocalDateTime(
    json: JsonObject,
    key: String,
    errors: MutableList<FieldError>,
): String? =
    json[key]?.takeUnless { it is JsonNull }?.let { element ->
        val str = asNonNullString(element)
        val isValid =
            str != null &&
                LOCAL_DATE_TIME_REGEX.matches(str) &&
                runCatching { LocalDateTime.parse(str) }.isSuccess
        if (isValid) {
            str
        } else {
            errors += FieldError(key, "Must be an ISO-8601 local date-time string without offset or null.")
            null
        }
    }

internal fun readNullableLocalDate(
    json: JsonObject,
    key: String,
    errors: MutableList<FieldError>,
): String? =
    json[key]?.takeUnless { it is JsonNull }?.let { element ->
        val str = asNonNullString(element)
        val isValid =
            str != null &&
                LOCAL_DATE_REGEX.matches(str) &&
                runCatching { LocalDate.parse(str) }.isSuccess
        if (isValid) {
            str
        } else {
            errors += FieldError(key, "Must be a valid YYYY-MM-DD date string or null.")
            null
        }
    }
