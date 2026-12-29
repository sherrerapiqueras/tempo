package com.mandrecode.tempo.backend.features.sync.domain.service

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.features.sync.domain.model.ChangeStamp
import com.mandrecode.tempo.backend.features.sync.domain.model.FieldMeta
import com.mandrecode.tempo.backend.features.sync.domain.model.RowSyncState
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOutcome
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskCompletion
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskPlacement
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskPriority
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskRecurrence
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskScheduling
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test
import java.util.UUID

class SyncMergeEngineTest {
    private val json = Json
    private val catUid = UUID.randomUUID()
    private val taskUid = UUID.randomUUID()

    private fun obj(raw: String) = json.parseToJsonElement(raw).jsonObject

    private fun baseTask(
        version: Long = 2L,
        fieldMeta: Map<String, FieldMeta> = emptyMap(),
    ): SyncTask {
        val defaultMeta = FieldMeta(version = 1L, effectiveUpdatedAtMs = 1_000L, actorId = "device-a")
        val keys =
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
            uid = taskUid,
            title = "Original",
            description = "Original desc",
            completion = TaskCompletion(isCompleted = false, completedAt = null),
            placement = TaskPlacement(categoryUid = catUid, sectionUid = null),
            parentTaskUid = null,
            scheduling =
                TaskScheduling(
                    priority = TaskPriority.MEDIUM,
                    reminderDate = null,
                    recurrence = TaskRecurrence(null, 1, null, null, null),
                    nextInstanceUid = null,
                    spawnEpoch = 0,
                ),
            rank = "a0",
            sync =
                RowSyncState(
                    version = version,
                    createdAtMs = 1_000L,
                    updatedAtMs = 1_000L,
                    fieldMeta = keys.associateWith { fieldMeta[it] ?: defaultMeta },
                    change = ChangeStamp("1", 1L),
                ),
        )
    }

    @Test
    fun `fast path applies all fields and increments version`() {
        val current = baseTask(version = 2L)
        val patch =
            (
                SyncPatchValidator.validateTaskPatch(
                    taskUid,
                    obj("""{"title":"Updated","isCompleted":true,"completedAt":"2026-07-21T10:00"}"""),
                    isCreate = false,
                ) as PatchValidationResult.Valid
            ).patch
        val res =
            SyncMergeEngine.mergeTask(
                current,
                patch,
                MergeContext(
                    baseVersion = 2L,
                    clientUpdatedAtMs = 2_000L,
                    serverNowMs = 2_000L,
                    actorId = "device-b",
                    nextChange = ChangeStamp("2", 2L),
                ),
            )

        assertThat(res.outcome).isEqualTo(SyncPushOutcome.APPLIED)
        assertThat(res.mutated).isTrue()
        assertThat(res.value.sync.version).isEqualTo(3L)
        assertThat(res.value.title).isEqualTo("Updated")
        assertThat(res.value.completion.isCompleted).isTrue()
        assertThat(res.value.completion.completedAt).isEqualTo("2026-07-21T10:00")
    }

    @Test
    fun `disjoint 3-way merge accepts untouched field despite stale baseVersion`() {
        val current =
            baseTask(
                version = 2L,
                fieldMeta =
                    mapOf(
                        "title" to FieldMeta(version = 2L, effectiveUpdatedAtMs = 5_000L, actorId = "device-a"),
                    ),
            )
        val patch =
            (
                SyncPatchValidator.validateTaskPatch(
                    taskUid,
                    obj("""{"description":"From B"}"""),
                    isCreate = false,
                ) as PatchValidationResult.Valid
            ).patch

        val res =
            SyncMergeEngine.mergeTask(
                current,
                patch,
                MergeContext(
                    baseVersion = 1L,
                    clientUpdatedAtMs = 2_000L,
                    serverNowMs = 5_000L,
                    actorId = "device-b",
                    nextChange = ChangeStamp("3", 3L),
                ),
            )

        assertThat(res.outcome).isEqualTo(SyncPushOutcome.MERGED)
        assertThat(res.mutated).isTrue()
        assertThat(res.value.title).isEqualTo("Original")
        assertThat(res.value.description).isEqualTo("From B")
        assertThat(res.conflictStrategies).containsExactly(SyncConstants.METRIC_STRATEGY_THREE_WAY_MERGE)
    }

    @Test
    fun `future client clock is clamped to serverNow plus 5 minutes`() {
        val serverNow = 10_000_000L
        val ctx =
            MergeContext(
                baseVersion = 1L,
                clientUpdatedAtMs = serverNow + 365L * 24L * 3600L * 1000L,
                serverNowMs = serverNow,
                actorId = "device-b",
                nextChange = ChangeStamp("3", 3L),
            )
        assertThat(ctx.effectiveUpdatedAtMs).isEqualTo(serverNow + SyncConstants.CLOCK_SKEW_TOLERANCE_MS)
    }

    @Test
    fun `same-millisecond tie breaks deterministically on higher deviceId`() {
        val current =
            baseTask(
                version = 2L,
                fieldMeta =
                    mapOf(
                        "title" to FieldMeta(version = 2L, effectiveUpdatedAtMs = 5_000L, actorId = "device-a"),
                    ),
            )
        val patch =
            (
                SyncPatchValidator.validateTaskPatch(
                    taskUid,
                    obj("""{"title":"From B"}"""),
                    isCreate = false,
                ) as PatchValidationResult.Valid
            ).patch

        val winResult =
            SyncMergeEngine.mergeTask(
                current,
                patch,
                MergeContext(
                    baseVersion = 1L,
                    clientUpdatedAtMs = 5_000L,
                    serverNowMs = 5_000L,
                    actorId = "device-b",
                    nextChange = ChangeStamp("3", 3L),
                ),
            )
        assertThat(winResult.value.title).isEqualTo("From B")
        assertThat(winResult.mutated).isTrue()
        assertThat(winResult.conflictStrategies).containsExactly(SyncConstants.METRIC_STRATEGY_LWW_CLAMPED)

        val loseResult =
            SyncMergeEngine.mergeTask(
                current,
                patch,
                MergeContext(
                    baseVersion = 1L,
                    clientUpdatedAtMs = 5_000L,
                    serverNowMs = 5_000L,
                    actorId = "device-0",
                    nextChange = ChangeStamp("3", 3L),
                ),
            )
        assertThat(loseResult.outcome).isEqualTo(SyncPushOutcome.MERGED)
        assertThat(loseResult.value.title).isEqualTo("Original")
        assertThat(loseResult.mutated).isFalse()
        assertThat(loseResult.value.sync.version).isEqualTo(2L)
    }

    @Test
    fun `category merge preserves untouched fields and updates explicit nulls`() {
        val current =
            SyncCategory(
                uid = catUid,
                name = "Groceries",
                color = "#4CAF50",
                icon = "cart",
                sectionsEnabled = true,
                rank = "a0",
                sync =
                    RowSyncState(
                        version = 1L,
                        createdAtMs = 1_000L,
                        updatedAtMs = 1_000L,
                        fieldMeta = emptyMap(),
                        change = ChangeStamp("1", 1L),
                    ),
            )
        val patch =
            (
                SyncPatchValidator.validateCategoryPatch(
                    catUid,
                    obj("""{"color":null,"name":"Market"}"""),
                ) as PatchValidationResult.Valid
            ).patch

        val res =
            SyncMergeEngine.mergeCategory(
                current,
                patch,
                MergeContext(1L, 2_000L, 2_000L, "device-a", ChangeStamp("2", 2L)),
            )

        assertThat(res.value.name).isEqualTo("Market")
        assertThat(res.value.color).isNull()
        assertThat(res.value.icon).isEqualTo("cart")
    }
}
