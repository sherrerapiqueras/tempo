package com.mandrecode.tempo.features.tasks.domain.util

import com.mandrecode.tempo.core.domain.model.UNSET_UID
import com.mandrecode.tempo.core.domain.util.UuidV5
import com.mandrecode.tempo.features.tasks.domain.model.Task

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

sealed interface SpawnTarget {
    data class CreateNew(
        val uid: String,
        val resolvedEpoch: Int,
    ) : SpawnTarget

    data class Reuse(
        val existing: Task,
        val resolvedEpoch: Int,
    ) : SpawnTarget
}

/**
 * Resolves the next recurring spawn target starting from [sourceTask]'s current `spawnEpoch`.
 *
 * Skips any candidate deterministic UUIDv5 that is already taken by a non-reusable task row
 * (completed, non-periodic, or subtask) or by a synced deletion tombstone by advancing `epoch`,
 * avoiding unintended reuse, `SQLiteConstraintException`, and server delete-wins resurrection.
 */
suspend fun resolveNextSpawnTarget(
    sourceTask: Task,
    findByUid: suspend (String) -> Task?,
    isTombstoneSynced: suspend (String) -> Boolean = { false },
): SpawnTarget {
    if (sourceTask.uid.isBlank()) {
        return SpawnTarget.CreateNew(uid = UNSET_UID, resolvedEpoch = sourceTask.spawnEpoch)
    }
    var epoch = sourceTask.spawnEpoch
    var resolved: SpawnTarget? = null
    while (resolved == null) {
        val candidateUid = RecurrenceSpawnIds.nextOccurrenceUid(sourceTask.uid, epoch)
        val existing = findByUid(candidateUid)
        when {
            existing == null && !isTombstoneSynced(candidateUid) -> {
                resolved = SpawnTarget.CreateNew(uid = candidateUid, resolvedEpoch = epoch)
            }

            existing != null &&
                !existing.isCompleted &&
                existing.parentTaskId == null &&
                existing.periodicity != null -> {
                resolved = SpawnTarget.Reuse(existing = existing, resolvedEpoch = epoch)
            }

            else -> {
                epoch++
            }
        }
    }
    return resolved
}
