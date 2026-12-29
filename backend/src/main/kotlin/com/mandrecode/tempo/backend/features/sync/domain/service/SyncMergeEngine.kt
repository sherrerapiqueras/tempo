package com.mandrecode.tempo.backend.features.sync.domain.service

import com.mandrecode.tempo.backend.features.sync.domain.model.ChangeStamp
import com.mandrecode.tempo.backend.features.sync.domain.model.FieldMeta
import com.mandrecode.tempo.backend.features.sync.domain.model.RowSyncState
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncMergeResult
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOutcome
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTaskSection
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskCompletion
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskPlacement
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskRecurrence
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskScheduling
import java.util.UUID

/**
 * Parameters describing a single incoming upsert operation for [SyncMergeEngine].
 */
data class MergeContext(
    val baseVersion: Long,
    val clientUpdatedAtMs: Long,
    val serverNowMs: Long,
    val actorId: String,
    val nextChange: ChangeStamp,
) {
    val effectiveUpdatedAtMs: Long =
        minOf(clientUpdatedAtMs, serverNowMs + SyncConstants.CLOCK_SKEW_TOLERANCE_MS)
}

/**
 * Pure, deterministic 3-way field-level merge engine implementing `docs/design/conflict-resolution.md`.
 */
object SyncMergeEngine {
    fun mergeCategory(
        current: SyncCategory,
        patch: ParsedCategoryPatch,
        ctx: MergeContext,
    ): SyncMergeResult<SyncCategory> {
        val state = MergeAccumulator(current.sync, ctx)
        var name = current.name
        var color = current.color
        var icon = current.icon
        var sectionsEnabled = current.sectionsEnabled
        var rank = current.rank

        if ("name" in patch.present && state.accept("name")) {
            name = checkNotNull(patch.name)
        }
        if ("color" in patch.present && state.accept("color")) {
            color = patch.color
        }
        if ("icon" in patch.present && state.accept("icon")) {
            icon = patch.icon
        }
        if ("sectionsEnabled" in patch.present && state.accept("sectionsEnabled")) {
            sectionsEnabled = checkNotNull(patch.sectionsEnabled)
        }
        if ("rank" in patch.present && state.accept("rank")) {
            rank = checkNotNull(patch.rank)
        }

        val updated =
            current.copy(
                name = name,
                color = color,
                icon = icon,
                sectionsEnabled = sectionsEnabled,
                rank = rank,
                sync = state.buildRowSyncState(),
            )
        return state.toResult(updated)
    }

    fun createSection(
        uid: UUID,
        patch: ParsedSectionPatch,
        ctx: MergeContext,
    ): SyncTaskSection {
        val meta = FieldMeta(version = 1L, effectiveUpdatedAtMs = ctx.effectiveUpdatedAtMs, actorId = ctx.actorId)
        val createdAtMs = patch.createdAtMs ?: ctx.effectiveUpdatedAtMs
        return SyncTaskSection(
            uid = uid,
            categoryUid = checkNotNull(patch.categoryUid),
            name = checkNotNull(patch.name),
            rank = checkNotNull(patch.rank),
            sync =
                RowSyncState(
                    version = 1L,
                    createdAtMs = createdAtMs,
                    updatedAtMs = ctx.effectiveUpdatedAtMs,
                    fieldMeta = mapOf("categoryUid" to meta, "name" to meta, "rank" to meta),
                    change = ctx.nextChange,
                ),
        )
    }

    fun mergeSection(
        current: SyncTaskSection,
        patch: ParsedSectionPatch,
        ctx: MergeContext,
    ): SyncMergeResult<SyncTaskSection> {
        val state = MergeAccumulator(current.sync, ctx)
        var name = current.name
        var rank = current.rank

        if ("name" in patch.present && state.accept("name")) {
            name = checkNotNull(patch.name)
        }
        if ("rank" in patch.present && state.accept("rank")) {
            rank = checkNotNull(patch.rank)
        }

        val updated =
            current.copy(
                name = name,
                rank = rank,
                sync = state.buildRowSyncState(),
            )
        return state.toResult(updated)
    }

    fun createTask(
        uid: UUID,
        patch: ParsedTaskPatch,
        ctx: MergeContext,
    ): SyncTask {
        val meta = FieldMeta(version = 1L, effectiveUpdatedAtMs = ctx.effectiveUpdatedAtMs, actorId = ctx.actorId)
        val createdAtMs = patch.text.createdAtMs ?: ctx.effectiveUpdatedAtMs
        val completionPatch = checkNotNull(patch.completion)
        val placementPatch = checkNotNull(patch.placement)
        val recurrencePatch = checkNotNull(patch.recurrence)
        val fieldKeys =
            listOf(
                "title",
                "description",
                "parentTaskUid",
                "priority",
                "reminderDate",
                "rank",
                "nextInstanceUid",
                "spawnEpoch",
                SyncPatchValidator.GROUP_COMPLETION,
                SyncPatchValidator.GROUP_RECURRENCE,
                SyncPatchValidator.GROUP_PLACEMENT,
            )
        return SyncTask(
            uid = uid,
            title = checkNotNull(patch.text.title),
            description = checkNotNull(patch.text.description),
            completion = TaskCompletion(completionPatch.isCompleted, completionPatch.completedAt),
            placement = TaskPlacement(placementPatch.categoryUid, placementPatch.sectionUid),
            parentTaskUid = patch.links.parentTaskUid,
            scheduling =
                TaskScheduling(
                    priority = patch.links.priority,
                    reminderDate = patch.links.reminderDate,
                    recurrence =
                        TaskRecurrence(
                            periodicity = recurrencePatch.periodicity,
                            periodicityInterval = recurrencePatch.periodicityInterval,
                            repeatDays = recurrencePatch.repeatDays,
                            monthDayOption = recurrencePatch.monthDayOption,
                            periodicityEndDate = recurrencePatch.periodicityEndDate,
                        ),
                    nextInstanceUid = patch.links.nextInstanceUid,
                    spawnEpoch = checkNotNull(patch.links.spawnEpoch),
                ),
            rank = checkNotNull(patch.text.rank),
            sync =
                RowSyncState(
                    version = 1L,
                    createdAtMs = createdAtMs,
                    updatedAtMs = ctx.effectiveUpdatedAtMs,
                    fieldMeta = fieldKeys.associateWith { meta },
                    change = ctx.nextChange,
                ),
        )
    }

    fun mergeTask(
        current: SyncTask,
        patch: ParsedTaskPatch,
        ctx: MergeContext,
    ): SyncMergeResult<SyncTask> {
        val state = MergeAccumulator(current.sync, ctx)
        val mergedTitle =
            if ("title" in patch.present && state.accept("title")) {
                checkNotNull(patch.text.title)
            } else {
                current.title
            }
        val mergedDescription =
            if ("description" in patch.present && state.accept("description")) {
                checkNotNull(patch.text.description)
            } else {
                current.description
            }
        val mergedRank =
            if ("rank" in patch.present && state.accept("rank")) {
                checkNotNull(patch.text.rank)
            } else {
                current.rank
            }
        val mergedParent =
            if ("parentTaskUid" in patch.present && state.accept("parentTaskUid")) {
                patch.links.parentTaskUid
            } else {
                current.parentTaskUid
            }
        val mergedCompletion = mergeCompletion(current.completion, patch.completion, state)
        val mergedPlacement = mergePlacement(current.placement, patch.placement, state)
        val mergedScheduling = mergeScheduling(current.scheduling, patch, state)

        val updated =
            current.copy(
                title = mergedTitle,
                description = mergedDescription,
                completion = mergedCompletion,
                placement = mergedPlacement,
                parentTaskUid = mergedParent,
                scheduling = mergedScheduling,
                rank = mergedRank,
                sync = state.buildRowSyncState(),
            )
        return state.toResult(updated)
    }

    private fun mergeCompletion(
        current: TaskCompletion,
        patch: ParsedTaskCompletionPatch?,
        state: MergeAccumulator,
    ): TaskCompletion =
        if (patch != null && state.accept(SyncPatchValidator.GROUP_COMPLETION)) {
            TaskCompletion(isCompleted = patch.isCompleted, completedAt = patch.completedAt)
        } else {
            current
        }

    private fun mergePlacement(
        current: TaskPlacement,
        patch: ParsedTaskPlacementPatch?,
        state: MergeAccumulator,
    ): TaskPlacement =
        if (patch != null && state.accept(SyncPatchValidator.GROUP_PLACEMENT)) {
            TaskPlacement(categoryUid = patch.categoryUid, sectionUid = patch.sectionUid)
        } else {
            current
        }

    private fun mergeScheduling(
        current: TaskScheduling,
        patch: ParsedTaskPatch,
        state: MergeAccumulator,
    ): TaskScheduling {
        val priority =
            if ("priority" in patch.present && state.accept("priority")) {
                patch.links.priority
            } else {
                current.priority
            }
        val reminderDate =
            if ("reminderDate" in patch.present && state.accept("reminderDate")) {
                patch.links.reminderDate
            } else {
                current.reminderDate
            }
        val nextInstanceUid =
            if ("nextInstanceUid" in patch.present && state.accept("nextInstanceUid")) {
                patch.links.nextInstanceUid
            } else {
                current.nextInstanceUid
            }
        val spawnEpoch =
            if ("spawnEpoch" in patch.present && state.accept("spawnEpoch")) {
                checkNotNull(patch.links.spawnEpoch)
            } else {
                current.spawnEpoch
            }
        val recurrencePatch = patch.recurrence
        val recurrence =
            if (recurrencePatch != null && state.accept(SyncPatchValidator.GROUP_RECURRENCE)) {
                TaskRecurrence(
                    periodicity = recurrencePatch.periodicity,
                    periodicityInterval = recurrencePatch.periodicityInterval,
                    repeatDays = recurrencePatch.repeatDays,
                    monthDayOption = recurrencePatch.monthDayOption,
                    periodicityEndDate = recurrencePatch.periodicityEndDate,
                )
            } else {
                current.recurrence
            }
        return TaskScheduling(
            priority = priority,
            reminderDate = reminderDate,
            recurrence = recurrence,
            nextInstanceUid = nextInstanceUid,
            spawnEpoch = spawnEpoch,
        )
    }

    internal fun shouldIncomingWin(
        existing: FieldMeta?,
        baseVersion: Long,
        incomingEffectiveMs: Long,
        incomingActorId: String,
    ): Boolean {
        if (existing == null || existing.version <= baseVersion) {
            return true
        }
        return when {
            incomingEffectiveMs > existing.effectiveUpdatedAtMs -> true
            incomingEffectiveMs < existing.effectiveUpdatedAtMs -> false
            else -> incomingActorId > existing.actorId
        }
    }

    private class MergeAccumulator(
        private val current: RowSyncState,
        private val ctx: MergeContext,
    ) {
        private val isFastPath = ctx.baseVersion == current.version
        private val nextVersion = current.version + 1L
        private val updatedMeta = current.fieldMeta.toMutableMap()
        private var anyAccepted = false
        private val strategies = mutableListOf<String>()

        fun accept(fieldKey: String): Boolean {
            if (isFastPath) {
                updatedMeta[fieldKey] = FieldMeta(nextVersion, ctx.effectiveUpdatedAtMs, ctx.actorId)
                anyAccepted = true
                return true
            }
            val existing = current.fieldMeta[fieldKey]
            val concurrent = existing != null && existing.version > ctx.baseVersion
            val wins = shouldIncomingWin(existing, ctx.baseVersion, ctx.effectiveUpdatedAtMs, ctx.actorId)
            strategies +=
                if (concurrent) {
                    SyncConstants.METRIC_STRATEGY_LWW_CLAMPED
                } else {
                    SyncConstants.METRIC_STRATEGY_THREE_WAY_MERGE
                }
            if (wins) {
                updatedMeta[fieldKey] = FieldMeta(nextVersion, ctx.effectiveUpdatedAtMs, ctx.actorId)
                anyAccepted = true
            }
            return wins
        }

        fun buildRowSyncState(): RowSyncState =
            if (!anyAccepted) {
                current
            } else {
                RowSyncState(
                    version = nextVersion,
                    createdAtMs = current.createdAtMs,
                    updatedAtMs = maxOf(current.updatedAtMs, ctx.effectiveUpdatedAtMs),
                    fieldMeta = updatedMeta.toMap(),
                    change = ctx.nextChange,
                )
            }

        fun <T> toResult(value: T): SyncMergeResult<T> =
            SyncMergeResult(
                outcome = if (isFastPath) SyncPushOutcome.APPLIED else SyncPushOutcome.MERGED,
                value = value,
                mutated = anyAccepted,
                conflictStrategies = strategies.toList(),
            )
    }
}
