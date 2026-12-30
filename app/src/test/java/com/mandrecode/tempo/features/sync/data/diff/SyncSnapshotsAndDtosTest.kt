package com.mandrecode.tempo.features.sync.data.diff

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.domain.model.DayOfWeek
import com.mandrecode.tempo.core.domain.model.MonthDayOption
import com.mandrecode.tempo.core.domain.model.Periodicity
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.features.cloud.data.remote.FieldErrorDto
import com.mandrecode.tempo.features.sync.data.remote.CategoryMembershipSummaryDto
import com.mandrecode.tempo.features.sync.data.remote.CategoryRecordDto
import com.mandrecode.tempo.features.sync.data.remote.SyncItemErrorDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPullResponseDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushItemResultDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushMutationDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushOperationDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushOutcomeDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushRequestDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushResponseDto
import com.mandrecode.tempo.features.sync.data.remote.SyncRecordEnvelopeDto
import com.mandrecode.tempo.features.sync.data.remote.TaskRecordDto
import com.mandrecode.tempo.features.sync.data.remote.TaskSectionRecordDto
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test

class SyncSnapshotsAndDtosTest {
    @Test
    fun givenPopulatedAndMinimalTaskEntities_whenSnapshotted_thenNormalizesRepeatDaysAndRoundTrips() {
        val fullEntity =
            TaskEntity(
                id = 1L,
                title = "Full",
                description = "Details",
                isCompleted = true,
                completedAt = LocalDateTime(2026, 12, 29, 9, 30),
                categoryId = 2L,
                sectionId = 3L,
                parentTaskId = 4L,
                priority = Priority.HIGH,
                reminderDate = LocalDateTime(2026, 12, 30, 8, 0),
                periodicity = Periodicity.WEEKLY,
                periodicityInterval = 2,
                repeatDays = setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY),
                monthDayOption = MonthDayOption.LAST_DAY,
                periodicityEndDate = LocalDate(2027, 1, 31),
                rank = "a0",
                nextInstanceId = 5L,
                spawnEpoch = 3,
                uid = "t-full",
                createdAt = 100L,
                updatedAt = 200L,
            )
        val snap = TaskSnapshot.fromEntity(fullEntity, "cat-1", "sec-1", "parent-1", "next-1")
        val encoded = SyncJson.SNAPSHOT.encodeToString(TaskSnapshot.serializer(), snap)
        val decoded = SyncJson.SNAPSHOT.decodeFromString(TaskSnapshot.serializer(), encoded)
        assertThat(decoded).isEqualTo(snap)
        assertThat(decoded.repeatDays).containsExactly(1, 5).inOrder()

        val minimalEntity =
            TaskEntity(
                id = 2L,
                title = "Min",
                description = "",
                categoryId = 2L,
                repeatDays = emptySet(),
                createdAt = 10L,
            )
        val minSnap = TaskSnapshot.fromEntity(minimalEntity, "cat-1", null, null, null)
        assertThat(minSnap.repeatDays).isNull()
        assertThat(minSnap.completedAt).isNull()
        val minJson = SyncJson.SNAPSHOT.encodeToString(TaskSnapshot.serializer(), minSnap)
        assertThat(SyncJson.SNAPSHOT.decodeFromString(TaskSnapshot.serializer(), minJson)).isEqualTo(minSnap)
    }

    @Test
    fun givenTaskRecordDtoWithAllFieldsAndMinimal_whenConverted_thenRoundTripsAndRedactsToString() {
        val fullRecord =
            TaskRecordDto(
                title = "Secret Title",
                description = "Secret Desc",
                isCompleted = true,
                completedAt = "2026-12-29T09:30",
                categoryUid = "cat-1",
                sectionUid = "sec-1",
                parentTaskUid = "parent-1",
                priority = "LOW",
                reminderDate = "2026-12-30T08:00",
                periodicity = "MONTHLY",
                periodicityInterval = 3,
                repeatDays = listOf(7, 2),
                monthDayOption = "FIRST_DAY",
                periodicityEndDate = "2027-06-01",
                rank = "a1",
                nextInstanceUid = "next-1",
                spawnEpoch = 1,
                createdAt = 10L,
                updatedAt = 20L,
            )
        val encoded = SyncJson.SNAPSHOT.encodeToString(TaskRecordDto.serializer(), fullRecord)
        assertThat(SyncJson.SNAPSHOT.decodeFromString(TaskRecordDto.serializer(), encoded)).isEqualTo(fullRecord)
        assertThat(TaskSnapshot.fromRecord(fullRecord).repeatDays).containsExactly(2, 7).inOrder()
        assertThat(fullRecord.toString()).doesNotContain("Secret Title")

        val minimalRecord =
            TaskRecordDto(
                title = "M",
                description = "",
                isCompleted = false,
                categoryUid = "cat-1",
                periodicityInterval = 1,
                rank = "a0",
                spawnEpoch = 0,
                createdAt = 1L,
                updatedAt = 2L,
            )
        assertThat(TaskSnapshot.fromRecord(minimalRecord).repeatDays).isNull()
        assertThat(
            SyncJson.SNAPSHOT.decodeFromString(
                TaskRecordDto.serializer(),
                SyncJson.SNAPSHOT.encodeToString(TaskRecordDto.serializer(), minimalRecord),
            ),
        ).isEqualTo(minimalRecord)
    }

    @Test
    fun givenCategoryAndSectionAndEnvelopeDtos_whenEncodedAndPrinted_thenRedactSensitiveFields() {
        val catEntity =
            CategoryEntity(
                id = 1L,
                name = "Work",
                color = "#fff",
                icon = "w",
                sectionsEnabled = true,
                rank = "a0",
                createdAt = 1L,
            )
        val catSnap = CategorySnapshot.fromEntity(catEntity)
        val catRec = CategoryRecordDto("Work", "#fff", "w", true, "a0", 1L, 2L)
        assertThat(CategorySnapshot.fromRecord(catRec)).isEqualTo(catSnap)
        assertThat(catRec.toString()).doesNotContain("Work")

        val secEntity = TaskSectionEntity(id = 2L, categoryId = 1L, name = "Now", rank = "a0", createdAt = 1L)
        val secSnap = TaskSectionSnapshot.fromEntity(secEntity, "cat-1")
        val secRec = TaskSectionRecordDto("cat-1", "Now", "a0", 1L, 2L)
        assertThat(TaskSectionSnapshot.fromRecord(secRec)).isEqualTo(secSnap)
        assertThat(secRec.toString()).doesNotContain("Now")

        val membership = CategoryMembershipSummaryDto("cat-uid-secret", "OWNER", "2026-01-01T00:00:00Z")
        val envelope = SyncRecordEnvelopeDto("uid-secret", "TASK", 2L, deleted = false, updatedAt = 5L)
        val pull =
            SyncPullResponseDto(
                "cursor-secret",
                false,
                "2026-01-01T00:00:00Z",
                180,
                listOf(envelope),
                listOf(membership),
            )
        val mutation = SyncPushMutationDto("uid-secret", "TASK", SyncPushOperationDto.DELETE, 1L, 5L)
        val request = SyncPushRequestDto("key-secret", "cursor-secret", listOf(mutation))
        val error = SyncItemErrorDto("VALIDATION_FAILED", "bad", false)
        val itemResult = SyncPushItemResultDto("uid-secret", "TASK", SyncPushOutcomeDto.REJECTED, error = error)
        val push = SyncPushResponseDto("key-secret", "2026-01-01T00:00:00Z", "cursor-secret", listOf(itemResult))

        listOf(
            membership.toString() to "cat-uid-secret",
            envelope.toString() to "uid-secret",
            pull.toString() to "cursor-secret",
            mutation.toString() to "uid-secret",
            request.toString() to "key-secret",
            itemResult.toString() to "uid-secret",
            push.toString() to "key-secret",
        ).forEach { (rendered, secret) ->
            assertThat(rendered).doesNotContain(secret)
        }
        assertThat(error.toString()).contains("VALIDATION_FAILED")

        val json = SyncJson.SNAPSHOT
        val envJson = json.encodeToString(SyncRecordEnvelopeDto.serializer(), envelope)
        assertThat(json.decodeFromString(SyncRecordEnvelopeDto.serializer(), envJson)).isEqualTo(envelope)
        val itemJson = json.encodeToString(SyncPushItemResultDto.serializer(), itemResult)
        assertThat(json.decodeFromString(SyncPushItemResultDto.serializer(), itemJson)).isEqualTo(itemResult)
        val pullJson = json.encodeToString(SyncPullResponseDto.serializer(), pull)
        assertThat(json.decodeFromString(SyncPullResponseDto.serializer(), pullJson)).isEqualTo(pull)
        val pushJson = json.encodeToString(SyncPushResponseDto.serializer(), push)
        assertThat(json.decodeFromString(SyncPushResponseDto.serializer(), pushJson)).isEqualTo(push)
    }

    @Test
    fun givenSyncItemErrorWithFieldErrors_whenSerializedAndPrinted_thenRoundTripsAndRedactsMessages() {
        val error =
            SyncItemErrorDto(
                code = "VALIDATION_FAILED",
                detail = "bad",
                retryable = false,
                errors = listOf(FieldErrorDto(field = "title", message = "Must not be blank.")),
            )
        val encoded = SyncJson.SNAPSHOT.encodeToString(SyncItemErrorDto.serializer(), error)
        assertThat(SyncJson.SNAPSHOT.decodeFromString(SyncItemErrorDto.serializer(), encoded)).isEqualTo(error)
        assertThat(error.toString()).contains("VALIDATION_FAILED")
        assertThat(error.toString()).contains("errorCount=1")
        assertThat(error.toString()).doesNotContain("Must not be blank.")
    }

    @Test
    fun givenEncodeDefaultsFalse_whenRoundTrippingSparseModels_thenPreservesDefaults() {
        val sparseJson =
            Json {
                encodeDefaults = false
                ignoreUnknownKeys = true
            }
        val bareTask =
            TaskSnapshot(
                title = "T",
                description = "",
                isCompleted = false,
                categoryUid = "c",
                rank = "a0",
                createdAt = 1L,
            )
        val bareJson = sparseJson.encodeToString(TaskSnapshot.serializer(), bareTask)
        assertThat(sparseJson.decodeFromString(TaskSnapshot.serializer(), bareJson)).isEqualTo(bareTask)
        val bareRec =
            TaskRecordDto(
                title = "T",
                description = "",
                isCompleted = false,
                categoryUid = "c",
                periodicityInterval = 1,
                rank = "a0",
                spawnEpoch = 0,
                createdAt = 1L,
                updatedAt = 2L,
            )
        val bareRecJson = sparseJson.encodeToString(TaskRecordDto.serializer(), bareRec)
        assertThat(sparseJson.decodeFromString(TaskRecordDto.serializer(), bareRecJson)).isEqualTo(bareRec)

        val bareCat = CategorySnapshot(name = "C", rank = "a0", createdAt = 1L)
        val bareCatJson = sparseJson.encodeToString(CategorySnapshot.serializer(), bareCat)
        assertThat(sparseJson.decodeFromString(CategorySnapshot.serializer(), bareCatJson)).isEqualTo(bareCat)
    }

    @Test
    fun givenEncodeDefaultsFalse_whenRoundTrippingEnvelopesAndPushItems_thenPreservesFields() {
        val sparseJson = Json { encodeDefaults = false }
        val bareEnv = SyncRecordEnvelopeDto("u1", "TASK", 1L, deleted = false, updatedAt = 2L)
        val envJson = sparseJson.encodeToString(SyncRecordEnvelopeDto.serializer(), bareEnv)
        assertThat(sparseJson.decodeFromString(SyncRecordEnvelopeDto.serializer(), envJson)).isEqualTo(bareEnv)
        val fullEnv =
            SyncRecordEnvelopeDto(
                uid = "u2",
                entityType = "TASK",
                version = 3L,
                deleted = true,
                deletedAt = 99L,
                updatedAt = 100L,
                payload = buildJsonObject { put("title", "x") },
            )
        val fullEnvJson = sparseJson.encodeToString(SyncRecordEnvelopeDto.serializer(), fullEnv)
        assertThat(sparseJson.decodeFromString(SyncRecordEnvelopeDto.serializer(), fullEnvJson)).isEqualTo(fullEnv)

        val appliedItem = SyncPushItemResultDto("u1", "TASK", SyncPushOutcomeDto.APPLIED)
        val appliedItemJson = sparseJson.encodeToString(SyncPushItemResultDto.serializer(), appliedItem)
        assertThat(sparseJson.decodeFromString(SyncPushItemResultDto.serializer(), appliedItemJson))
            .isEqualTo(appliedItem)
        val nullError = SyncItemErrorDto("FORBIDDEN", "no", false)
        assertThat(nullError.errors).isNull()
        assertThat(nullError.toString()).contains("errorCount=0")
        val fullItem =
            SyncPushItemResultDto(
                uid = "u2",
                entityType = "TASK",
                status = SyncPushOutcomeDto.REJECTED,
                record = fullEnv,
                error = nullError,
            )
        val fullItemJson = sparseJson.encodeToString(SyncPushItemResultDto.serializer(), fullItem)
        assertThat(sparseJson.decodeFromString(SyncPushItemResultDto.serializer(), fullItemJson))
            .isEqualTo(fullItem)
    }

    @Test
    fun givenFullyPopulatedTaskSnapshotAndCategory_whenEncodedWithoutDefaults_thenRetainsAllValues() {
        val sparseJson = Json { encodeDefaults = false }
        val fullTask =
            TaskSnapshot(
                title = "Full",
                description = "Desc",
                isCompleted = true,
                completedAt = "2026-12-29T09:00",
                categoryUid = "cat-1",
                sectionUid = "sec-1",
                parentTaskUid = "par-1",
                priority = "HIGH",
                reminderDate = "2026-12-30T08:00",
                periodicity = "WEEKLY",
                periodicityInterval = 2,
                repeatDays = listOf(1, 5),
                monthDayOption = "LAST_DAY",
                periodicityEndDate = "2027-01-31",
                rank = "a1",
                nextInstanceUid = "next-1",
                spawnEpoch = 4,
                createdAt = 1L,
            )
        val fullTaskJson = sparseJson.encodeToString(TaskSnapshot.serializer(), fullTask)
        assertThat(sparseJson.decodeFromString(TaskSnapshot.serializer(), fullTaskJson)).isEqualTo(fullTask)

        val fullCat =
            CategorySnapshot(
                name = "Work",
                color = "#123456",
                icon = "work",
                sectionsEnabled = true,
                rank = "b0",
                createdAt = 1L,
            )
        val fullCatJson = sparseJson.encodeToString(CategorySnapshot.serializer(), fullCat)
        assertThat(sparseJson.decodeFromString(CategorySnapshot.serializer(), fullCatJson)).isEqualTo(fullCat)
    }

    @Test
    fun givenFullyPopulatedTaskRecordDto_whenEncodedWithoutDefaults_thenRetainsAllValues() {
        val sparseJson = Json { encodeDefaults = false }
        val fullRec =
            TaskRecordDto(
                title = "Full",
                description = "Desc",
                isCompleted = true,
                completedAt = "2026-12-29T09:00",
                categoryUid = "cat-1",
                sectionUid = "sec-1",
                parentTaskUid = "par-1",
                priority = "HIGH",
                reminderDate = "2026-12-30T08:00",
                periodicity = "WEEKLY",
                periodicityInterval = 2,
                repeatDays = listOf(1, 5),
                monthDayOption = "LAST_DAY",
                periodicityEndDate = "2027-01-31",
                rank = "a1",
                nextInstanceUid = "next-1",
                spawnEpoch = 4,
                createdAt = 1L,
                updatedAt = 2L,
            )
        val fullRecJson = sparseJson.encodeToString(TaskRecordDto.serializer(), fullRec)
        assertThat(sparseJson.decodeFromString(TaskRecordDto.serializer(), fullRecJson)).isEqualTo(fullRec)
    }
}
