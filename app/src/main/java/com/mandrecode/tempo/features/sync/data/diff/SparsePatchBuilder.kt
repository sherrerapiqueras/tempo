package com.mandrecode.tempo.features.sync.data.diff

import com.mandrecode.tempo.features.sync.data.remote.SyncPushMutationDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushRequestDto
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Pure-Kotlin 3-way sparse patch generator and request batch chunker (#294) enforcing the atomic
 * merge groups defined in `docs/design/conflict-resolution.md`:
 * - **Completion:** `(isCompleted, completedAt)`
 * - **Recurrence:** `(periodicity, periodicityInterval, repeatDays, monthDayOption, periodicityEndDate)`
 * - **Placement:** `(categoryUid, sectionUid)`
 */
object SparsePatchBuilder {
    const val MAX_BATCH_MUTATIONS = 100
    const val MAX_BATCH_BODY_BYTES = 900_000

    fun diffCategory(
        previous: CategorySnapshot?,
        current: CategorySnapshot,
    ): JsonObject? {
        val patch =
            buildJsonObject {
                if (previous == null || previous.name != current.name) put("name", JsonPrimitive(current.name))
                if (previous == null || previous.color != current.color) putNullable("color", current.color)
                if (previous == null || previous.icon != current.icon) putNullable("icon", current.icon)
                if (previous == null || previous.sectionsEnabled != current.sectionsEnabled) {
                    put("sectionsEnabled", JsonPrimitive(current.sectionsEnabled))
                }
                if (previous == null || previous.rank != current.rank) put("rank", JsonPrimitive(current.rank))
                if (previous == null) put("createdAt", JsonPrimitive(current.createdAt))
            }
        return patch.takeIf { it.isNotEmpty() }
    }

    fun diffSection(
        previous: TaskSectionSnapshot?,
        current: TaskSectionSnapshot,
    ): JsonObject? {
        val patch =
            buildJsonObject {
                if (previous == null || previous.categoryUid != current.categoryUid) {
                    put("categoryUid", JsonPrimitive(current.categoryUid))
                }
                if (previous == null || previous.name != current.name) put("name", JsonPrimitive(current.name))
                if (previous == null || previous.rank != current.rank) put("rank", JsonPrimitive(current.rank))
                if (previous == null) put("createdAt", JsonPrimitive(current.createdAt))
            }
        return patch.takeIf { it.isNotEmpty() }
    }

    fun diffTask(
        previous: TaskSnapshot?,
        current: TaskSnapshot,
    ): JsonObject? {
        val patch =
            buildJsonObject {
                appendTaskCoreFields(previous, current)
                appendTaskAtomicGroups(previous, current)
                appendTaskMetadataFields(previous, current)
            }
        return patch.takeIf { it.isNotEmpty() }
    }

    /**
     * Splits [items] into sequential batches respecting [maxMutations] and [maxBodyBytes] UTF-8 of
     * serialized [SyncPushRequestDto] JSON (leaving headroom below the 1 MiB server limit).
     */
    fun <T> chunkMutations(
        items: List<T>,
        cursor: String?,
        idempotencyKeyPlaceholder: String,
        maxMutations: Int = MAX_BATCH_MUTATIONS,
        maxBodyBytes: Int = MAX_BATCH_BODY_BYTES,
        toMutation: (T) -> SyncPushMutationDto,
    ): List<List<T>> {
        if (items.isEmpty()) return emptyList()
        val batches = mutableListOf<List<T>>()
        var currentBatch = mutableListOf<T>()
        var currentMutations = mutableListOf<SyncPushMutationDto>()
        val overheadBytes = estimateRequestBytes(idempotencyKeyPlaceholder, cursor, emptyList())

        for (item in items) {
            val mutation = toMutation(item)
            val candidateBytes =
                if (currentBatch.isEmpty()) {
                    overheadBytes +
                        SyncJson.PUSH_WIRE
                            .encodeToString(SyncPushMutationDto.serializer(), mutation)
                            .encodeToByteArray()
                            .size
                } else {
                    estimateRequestBytes(idempotencyKeyPlaceholder, cursor, currentMutations + mutation)
                }
            if (currentBatch.size >= maxMutations || (currentBatch.isNotEmpty() && candidateBytes > maxBodyBytes)) {
                batches += currentBatch
                currentBatch = mutableListOf()
                currentMutations = mutableListOf()
            }
            currentBatch += item
            currentMutations += mutation
        }
        if (currentBatch.isNotEmpty()) batches += currentBatch
        return batches
    }

    fun serializePushRequest(request: SyncPushRequestDto): String =
        SyncJson.PUSH_WIRE.encodeToString(SyncPushRequestDto.serializer(), request)
}

private fun JsonObjectBuilder.appendTaskCoreFields(
    previous: TaskSnapshot?,
    current: TaskSnapshot,
) {
    if (previous == null || previous.title != current.title) put("title", JsonPrimitive(current.title))
    if (previous == null || previous.description != current.description) {
        put("description", JsonPrimitive(current.description))
    }
    if (previous == null || previous.parentTaskUid != current.parentTaskUid) {
        putNullable("parentTaskUid", current.parentTaskUid)
    }
    if (previous == null || previous.priority != current.priority) putNullable("priority", current.priority)
    if (previous == null || previous.reminderDate != current.reminderDate) {
        putNullable("reminderDate", current.reminderDate)
    }
}

private fun JsonObjectBuilder.appendTaskAtomicGroups(
    previous: TaskSnapshot?,
    current: TaskSnapshot,
) {
    val completionChanged =
        previous == null ||
            previous.isCompleted != current.isCompleted ||
            previous.completedAt != current.completedAt
    if (completionChanged) {
        put("isCompleted", JsonPrimitive(current.isCompleted))
        putNullable("completedAt", current.completedAt)
    }
    val placementChanged =
        previous == null ||
            previous.categoryUid != current.categoryUid ||
            previous.sectionUid != current.sectionUid
    if (placementChanged) {
        put("categoryUid", JsonPrimitive(current.categoryUid))
        putNullable("sectionUid", current.sectionUid)
    }
    if (previous == null || hasRecurrenceChanged(previous, current)) {
        putNullable("periodicity", current.periodicity)
        put("periodicityInterval", JsonPrimitive(current.periodicityInterval))
        putNullableIntList("repeatDays", current.repeatDays)
        putNullable("monthDayOption", current.monthDayOption)
        putNullable("periodicityEndDate", current.periodicityEndDate)
    }
}

private fun hasRecurrenceChanged(
    previous: TaskSnapshot,
    current: TaskSnapshot,
): Boolean =
    previous.periodicity != current.periodicity ||
        previous.periodicityInterval != current.periodicityInterval ||
        previous.repeatDays != current.repeatDays ||
        previous.monthDayOption != current.monthDayOption ||
        previous.periodicityEndDate != current.periodicityEndDate

private fun JsonObjectBuilder.appendTaskMetadataFields(
    previous: TaskSnapshot?,
    current: TaskSnapshot,
) {
    if (previous == null || previous.rank != current.rank) put("rank", JsonPrimitive(current.rank))
    if (previous == null || previous.nextInstanceUid != current.nextInstanceUid) {
        putNullable("nextInstanceUid", current.nextInstanceUid)
    }
    if (previous == null || previous.spawnEpoch != current.spawnEpoch) {
        put("spawnEpoch", JsonPrimitive(current.spawnEpoch))
    }
    if (previous == null) put("createdAt", JsonPrimitive(current.createdAt))
}

private fun estimateRequestBytes(
    idempotencyKey: String,
    cursor: String?,
    mutations: List<SyncPushMutationDto>,
): Int =
    SparsePatchBuilder
        .serializePushRequest(
            SyncPushRequestDto(idempotencyKey = idempotencyKey, cursor = cursor, mutations = mutations),
        ).encodeToByteArray()
        .size

private fun JsonObjectBuilder.putNullable(
    key: String,
    value: String?,
) {
    put(key, if (value == null) JsonNull else JsonPrimitive(value))
}

private fun JsonObjectBuilder.putNullableIntList(
    key: String,
    value: List<Int>?,
) {
    val element: JsonElement = if (value == null) JsonNull else JsonArray(value.map { JsonPrimitive(it) })
    put(key, element)
}
