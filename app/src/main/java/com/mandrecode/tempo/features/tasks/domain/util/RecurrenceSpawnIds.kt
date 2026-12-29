package com.mandrecode.tempo.features.tasks.domain.util

import com.mandrecode.tempo.core.domain.model.UNSET_UID
import com.mandrecode.tempo.core.domain.util.UuidV5

/**
 * Deterministic UUIDv5 identifiers for recurring-task spawns (`docs/design/conflict-resolution.md` §6).
 *
 * Ensures two offline devices completing the same periodic occurrence converge on the same
 * next-occurrence `uid` and cloned subtask `uid`s instead of forking duplicate series.
 */
object RecurrenceSpawnIds {
    const val TEMPO_RECURRENCE_NAMESPACE = "7c8e5c4a-9b2f-4e1d-8a3c-6f5d4b2a1e90"

    fun nextOccurrenceUid(
        sourceUid: String,
        spawnEpoch: Int,
    ): String {
        if (sourceUid.isBlank()) return UNSET_UID
        return UuidV5.generate(TEMPO_RECURRENCE_NAMESPACE, "$sourceUid:next:$spawnEpoch")
    }

    fun clonedSubtaskUid(
        nextInstanceUid: String,
        originalSubtaskUid: String,
    ): String {
        if (nextInstanceUid.isBlank() || originalSubtaskUid.isBlank()) return UNSET_UID
        return UuidV5.generate(TEMPO_RECURRENCE_NAMESPACE, "$nextInstanceUid:subtask:$originalSubtaskUid")
    }
}
