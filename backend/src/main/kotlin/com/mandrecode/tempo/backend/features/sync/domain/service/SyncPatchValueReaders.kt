package com.mandrecode.tempo.backend.features.sync.domain.service

import com.mandrecode.tempo.backend.core.http.FieldError
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.util.UUID

internal fun checkAllowedKeys(
    json: JsonObject,
    allowed: Set<String>,
    errors: MutableList<FieldError>,
) {
    json.keys.filterNot { it in allowed }.sorted().forEach { unknown ->
        errors += FieldError(unknown, "Unknown patch field.")
    }
}

internal fun checkAtomicGroup(
    json: JsonObject,
    groupKeys: Set<String>,
    groupName: String,
    errors: MutableList<FieldError>,
) {
    groupKeys.filterNot { it in json }.sorted().forEach { key ->
        errors += FieldError(key, "Required when patching atomic group '$groupName'.")
    }
}

internal fun requireKeysForCreate(
    json: JsonObject,
    required: List<String>,
    errors: MutableList<FieldError>,
) {
    required.filterNot { it in json }.forEach { key ->
        errors += FieldError(key, "Required when creating a record (baseVersion = 0).")
    }
}

internal fun readOptionalBoolean(
    json: JsonObject,
    key: String,
    errors: MutableList<FieldError>,
): Boolean? =
    json[key]?.let { element ->
        val primitive = element as? JsonPrimitive
        val value = if (primitive != null && !primitive.isString) primitive.booleanOrNull else null
        if (value == null) errors += FieldError(key, "Must be a boolean.")
        value
    }

internal fun readOptionalLong(
    json: JsonObject,
    key: String,
    errors: MutableList<FieldError>,
): Long? =
    json[key]?.let { element ->
        val primitive = element as? JsonPrimitive
        val value = if (primitive != null && !primitive.isString) primitive.longOrNull else null
        if (value == null) errors += FieldError(key, "Must be a 64-bit integer.")
        value
    }

internal fun readOptionalInt(
    json: JsonObject,
    key: String,
    minValue: Int,
    errors: MutableList<FieldError>,
): Int? =
    json[key]?.let { element ->
        val primitive = element as? JsonPrimitive
        val value = if (primitive != null && !primitive.isString) primitive.intOrNull else null
        if (value != null && value >= minValue) {
            value
        } else {
            errors += FieldError(key, "Must be an integer >= $minValue.")
            null
        }
    }

internal fun readOptionalUuid(
    json: JsonObject,
    key: String,
    errors: MutableList<FieldError>,
): UUID? =
    json[key]?.let { element ->
        val uuid = asNonNullString(element)?.let(::parseSyncUuid)
        if (uuid == null) errors += FieldError(key, "Must be a valid UUID string.")
        uuid
    }

internal fun readNullableUuid(
    json: JsonObject,
    key: String,
    errors: MutableList<FieldError>,
): UUID? =
    json[key]?.takeUnless { it is JsonNull }?.let { element ->
        val uuid = asNonNullString(element)?.let(::parseSyncUuid)
        if (uuid == null) errors += FieldError(key, "Must be a valid UUID string or null.")
        uuid
    }

internal fun <E : Enum<E>> readNullableEnum(
    json: JsonObject,
    key: String,
    values: List<E>,
    errors: MutableList<FieldError>,
): E? =
    json[key]?.takeUnless { it is JsonNull }?.let { element ->
        val str = asNonNullString(element)
        val parsed = values.firstOrNull { it.name == str }
        if (parsed == null) errors += FieldError(key, "Must be one of ${values.map { it.name }} or null.")
        parsed
    }

internal fun readNullableRepeatDays(
    json: JsonObject,
    errors: MutableList<FieldError>,
): List<Int>? =
    json["repeatDays"]?.takeUnless { it is JsonNull }?.let { element ->
        val array = element as? JsonArray
        val parsed =
            array
                ?.takeIf { it.size <= SyncConstants.MAX_REPEAT_DAYS }
                ?.mapNotNull { item ->
                    (item as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
                }
        val valid =
            array != null &&
                parsed != null &&
                parsed.size == array.size &&
                parsed.all { it in SyncConstants.MIN_ISO_DAY..SyncConstants.MAX_ISO_DAY } &&
                parsed.toSet().size == parsed.size
        if (valid) {
            checkNotNull(parsed).sorted()
        } else {
            errors += FieldError("repeatDays", "Must contain at most 7 unique ISO day integers (1..7) or null.")
            null
        }
    }
