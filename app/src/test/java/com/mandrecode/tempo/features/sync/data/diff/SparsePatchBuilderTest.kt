package com.mandrecode.tempo.features.sync.data.diff

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.sync.data.remote.SyncPushMutationDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushOperationDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushRequestDto
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test

class SparsePatchBuilderTest {
    private val baseTask =
        TaskSnapshot(
            title = "Buy milk",
            description = "Whole milk",
            isCompleted = false,
            completedAt = null,
            categoryUid = "cat-1",
            sectionUid = "sec-1",
            parentTaskUid = null,
            priority = "MEDIUM",
            reminderDate = "2026-12-29T10:00",
            periodicity = "WEEKLY",
            periodicityInterval = 1,
            repeatDays = listOf(1, 3, 5),
            monthDayOption = null,
            periodicityEndDate = "2027-01-31",
            rank = "a0",
            nextInstanceUid = null,
            spawnEpoch = 0,
            createdAt = 1000L,
        )

    @Test
    fun givenNewTask_whenDiffedAgainstNull_thenIncludesAllFieldsAndCreatedAt() {
        val patch = SparsePatchBuilder.diffTask(previous = null, current = baseTask)!!

        assertThat(patch.keys).containsAtLeast(
            "title",
            "description",
            "isCompleted",
            "completedAt",
            "categoryUid",
            "sectionUid",
            "parentTaskUid",
            "priority",
            "reminderDate",
            "periodicity",
            "periodicityInterval",
            "repeatDays",
            "monthDayOption",
            "periodicityEndDate",
            "rank",
            "nextInstanceUid",
            "spawnEpoch",
            "createdAt",
        )
        assertThat(patch).doesNotContainKey("updatedAt")
        assertThat(patch["completedAt"]).isEqualTo(JsonNull)
    }

    @Test
    fun givenUnchangedTask_whenDiffed_thenReturnsNull() {
        assertThat(SparsePatchBuilder.diffTask(baseTask, baseTask)).isNull()
    }

    @Test
    fun givenOnlyTitleChanged_whenDiffed_thenEmitsOnlyTitleWithoutCreatedAt() {
        val patch = SparsePatchBuilder.diffTask(baseTask, baseTask.copy(title = "Buy oat milk"))!!

        assertThat(patch.keys).containsExactly("title")
        assertThat(patch["title"]).isEqualTo(JsonPrimitive("Buy oat milk"))
    }

    @Test
    fun givenCompletionChanged_whenDiffed_thenEmitsFullCompletionAtomicGroup() {
        val patch =
            SparsePatchBuilder.diffTask(
                baseTask,
                baseTask.copy(isCompleted = true, completedAt = "2026-12-29T12:00"),
            )!!

        assertThat(patch.keys).containsExactly("isCompleted", "completedAt")
        assertThat(patch["isCompleted"]).isEqualTo(JsonPrimitive(true))
        assertThat(patch["completedAt"]).isEqualTo(JsonPrimitive("2026-12-29T12:00"))
    }

    @Test
    fun givenOnlyPeriodicityIntervalChanged_whenDiffed_thenEmitsFullRecurrenceAtomicGroup() {
        val patch = SparsePatchBuilder.diffTask(baseTask, baseTask.copy(periodicityInterval = 2))!!

        assertThat(patch.keys).containsExactly(
            "periodicity",
            "periodicityInterval",
            "repeatDays",
            "monthDayOption",
            "periodicityEndDate",
        )
        assertThat(patch["repeatDays"]).isEqualTo(JsonArray(listOf(1, 3, 5).map { JsonPrimitive(it) }))
    }

    @Test
    fun givenOnlySectionCleared_whenDiffed_thenEmitsFullPlacementAtomicGroupWithExplicitNull() {
        val patch = SparsePatchBuilder.diffTask(baseTask, baseTask.copy(sectionUid = null))!!

        assertThat(patch.keys).containsExactly("categoryUid", "sectionUid")
        assertThat(patch["categoryUid"]).isEqualTo(JsonPrimitive("cat-1"))
        assertThat(patch["sectionUid"]).isEqualTo(JsonNull)
    }

    @Test
    fun givenNullableFieldsCleared_whenSerialized_thenKeepsNullInsidePatchAndOmitsPatchOnDelete() {
        val patch = SparsePatchBuilder.diffTask(baseTask, baseTask.copy(priority = null))!!
        val json =
            SparsePatchBuilder.serializePushRequest(
                SyncPushRequestDto(
                    idempotencyKey = "k-1",
                    cursor = null,
                    mutations =
                        listOf(
                            SyncPushMutationDto(
                                uid = "u-1",
                                entityType = "TASK",
                                operation = SyncPushOperationDto.UPSERT,
                                baseVersion = 2L,
                                clientUpdatedAt = 5000L,
                                patch = patch,
                            ),
                            SyncPushMutationDto(
                                uid = "u-2",
                                entityType = "TASK",
                                operation = SyncPushOperationDto.DELETE,
                                baseVersion = 1L,
                                clientUpdatedAt = 5001L,
                            ),
                        ),
                ),
            )

        assertThat(json).contains(""""priority":null""")
        assertThat(json).doesNotContain(""""cursor":null""")
        assertThat(json).contains(
            """"uid":"u-2","entityType":"TASK","operation":"DELETE","baseVersion":1,"clientUpdatedAt":5001}""",
        )
    }

    @Test
    fun givenCategoryAndSectionDiffs_whenChangedOrCleared_thenHandlesExplicitNullsAndZeroDiff() {
        val cat = CategorySnapshot("Work", "#fff", "work", true, "a0", 10L)
        assertThat(SparsePatchBuilder.diffCategory(cat, cat)).isNull()
        val catPatch = SparsePatchBuilder.diffCategory(cat, cat.copy(color = null))!!
        assertThat(catPatch.keys).containsExactly("color")
        assertThat(catPatch["color"]).isEqualTo(JsonNull)
        assertThat(SparsePatchBuilder.diffCategory(null, cat)!!.keys).containsAtLeast("name", "createdAt")

        val sec = TaskSectionSnapshot("cat-1", "Now", "a0", 20L)
        assertThat(SparsePatchBuilder.diffSection(sec, sec)).isNull()
        val secPatch = SparsePatchBuilder.diffSection(sec, sec.copy(name = "Later"))!!
        assertThat(secPatch.keys).containsExactly("name")
        assertThat(SparsePatchBuilder.diffSection(null, sec)!!.keys).containsAtLeast("categoryUid", "createdAt")
    }

    @Test
    fun givenMoreThan100Items_whenChunked_thenSplitsByCountLimit() {
        val items = (1..205).map { "u-$it" }
        val chunks =
            SparsePatchBuilder.chunkMutations(
                items = items,
                cursor = "c1",
                idempotencyKeyPlaceholder = "00000000-0000-4000-8000-000000000099",
            ) { uid ->
                SyncPushMutationDto(
                    uid = uid,
                    entityType = "TASK",
                    operation = SyncPushOperationDto.DELETE,
                    baseVersion = 1L,
                    clientUpdatedAt = 1L,
                )
            }

        assertThat(chunks.map { it.size }).containsExactly(100, 100, 5).inOrder()
    }

    @Test
    fun givenLargePayloads_whenChunked_thenSplitsByByteLimit() {
        val bigDesc = "x".repeat(400_000)
        val items = listOf("u-1", "u-2", "u-3")
        val chunks =
            SparsePatchBuilder.chunkMutations(
                items = items,
                cursor = null,
                idempotencyKeyPlaceholder = "00000000-0000-4000-8000-000000000099",
                maxBodyBytes = 900_000,
            ) { uid ->
                SyncPushMutationDto(
                    uid = uid,
                    entityType = "TASK",
                    operation = SyncPushOperationDto.UPSERT,
                    baseVersion = 1L,
                    clientUpdatedAt = 1L,
                    patch = SparsePatchBuilder.diffTask(baseTask, baseTask.copy(description = bigDesc)),
                )
            }

        assertThat(chunks).hasSize(2)
        assertThat(chunks[0]).containsExactly("u-1", "u-2")
        assertThat(chunks[1]).containsExactly("u-3")
    }
}
