package com.mandrecode.tempo.backend.features.sync.domain.service

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test
import java.util.UUID

class SyncPatchValidatorTest {
    private val json = Json

    private fun obj(raw: String) = json.parseToJsonElement(raw).jsonObject

    @Test
    fun `category patch rejects Inbox UID and unknown fields`() {
        val inbox =
            SyncPatchValidator.validateCategoryPatch(
                SyncConstants.INBOX_CATEGORY_UID,
                obj("""{"name":"Inbox"}"""),
            )
        assertThat((inbox as PatchValidationResult.Invalid).rejection.code)
            .isEqualTo(ErrorCode.INBOX_NOT_SHAREABLE)

        val unknown =
            SyncPatchValidator.validateCategoryPatch(
                UUID.randomUUID(),
                obj("""{"name":"Work","isDefault":true}"""),
            )
        assertThat((unknown as PatchValidationResult.Invalid).rejection.code)
            .isEqualTo(ErrorCode.VALIDATION_FAILED)
    }

    @Test
    fun `category patch preserves explicit null vs omitted keys`() {
        val res =
            SyncPatchValidator.validateCategoryPatch(
                UUID.randomUUID(),
                obj("""{"color":null,"name":"Groceries"}"""),
            ) as PatchValidationResult.Valid

        assertThat(res.patch.present).containsExactly("color", "name")
        assertThat(res.patch.color).isNull()
        assertThat(res.patch.icon).isNull()
        assertThat("icon" in res.patch.present).isFalse()
    }

    @Test
    fun `section patch rejects Inbox categoryUid and missing create fields`() {
        val inbox =
            SyncPatchValidator.validateSectionPatch(
                obj("""{"categoryUid":"${SyncConstants.INBOX_CATEGORY_UID}","name":"S","rank":"a0"}"""),
                isCreate = true,
            )
        assertThat((inbox as PatchValidationResult.Invalid).rejection.code)
            .isEqualTo(ErrorCode.INBOX_NOT_SHAREABLE)

        val missing =
            SyncPatchValidator.validateSectionPatch(
                obj("""{"categoryUid":"${UUID.randomUUID()}"}"""),
                isCreate = true,
            )
        assertThat((missing as PatchValidationResult.Invalid).rejection.code)
            .isEqualTo(ErrorCode.VALIDATION_FAILED)
    }

    @Test
    fun `task patch rejects partial atomic groups on update`() {
        val taskUid = UUID.randomUUID()
        val catUid = UUID.randomUUID()

        val partialCompletion =
            SyncPatchValidator.validateTaskPatch(
                taskUid,
                obj("""{"isCompleted":true}"""),
                isCreate = false,
            )
        assertThat((partialCompletion as PatchValidationResult.Invalid).rejection.code)
            .isEqualTo(ErrorCode.VALIDATION_FAILED)

        val partialPlacement =
            SyncPatchValidator.validateTaskPatch(
                taskUid,
                obj("""{"categoryUid":"$catUid"}"""),
                isCreate = false,
            )
        assertThat((partialPlacement as PatchValidationResult.Invalid).rejection.code)
            .isEqualTo(ErrorCode.VALIDATION_FAILED)

        val partialRecurrence =
            SyncPatchValidator.validateTaskPatch(
                taskUid,
                obj("""{"periodicity":"WEEKLY","periodicityInterval":1}"""),
                isCreate = false,
            )
        assertThat((partialRecurrence as PatchValidationResult.Invalid).rejection.code)
            .isEqualTo(ErrorCode.VALIDATION_FAILED)
    }

    @Test
    fun `task patch validates self parent, repeatDays, dates, and rank`() {
        val taskUid = UUID.randomUUID()
        val selfParent =
            SyncPatchValidator.validateTaskPatch(
                taskUid,
                obj("""{"parentTaskUid":"$taskUid"}"""),
                isCreate = false,
            )
        assertThat((selfParent as PatchValidationResult.Invalid).rejection.code)
            .isEqualTo(ErrorCode.VALIDATION_FAILED)

        val dupRepeatDays =
            SyncPatchValidator.validateTaskPatch(
                taskUid,
                obj(
                    """
                    {
                        "periodicity":"WEEKLY",
                        "periodicityInterval":1,
                        "repeatDays":[1,1],
                        "monthDayOption":null,
                        "periodicityEndDate":"2026-12-31"
                    }
                    """.trimIndent(),
                ),
                isCreate = false,
            )
        assertThat((dupRepeatDays as PatchValidationResult.Invalid).rejection.code)
            .isEqualTo(ErrorCode.VALIDATION_FAILED)

        val badDate =
            SyncPatchValidator.validateTaskPatch(
                taskUid,
                obj("""{"reminderDate":"2026-07-21T10:00Z"}"""),
                isCreate = false,
            )
        assertThat((badDate as PatchValidationResult.Invalid).rejection.code)
            .isEqualTo(ErrorCode.VALIDATION_FAILED)

        val badRank =
            SyncPatchValidator.validateTaskPatch(
                taskUid,
                obj("""{"rank":"bad rank"}"""),
                isCreate = false,
            )
        assertThat((badRank as PatchValidationResult.Invalid).rejection.code)
            .isEqualTo(ErrorCode.VALIDATION_FAILED)
    }

    @Test
    fun `valid full task create parses cleanly`() {
        val catUid = UUID.randomUUID()
        val result =
            SyncPatchValidator.validateTaskPatch(
                UUID.randomUUID(),
                obj(
                    """
                    {
                        "title":"Buy milk",
                        "description":"2L whole",
                        "isCompleted":false,
                        "completedAt":null,
                        "categoryUid":"$catUid",
                        "sectionUid":null,
                        "priority":"HIGH",
                        "reminderDate":"2026-07-21T09:30",
                        "periodicity":"WEEKLY",
                        "periodicityInterval":2,
                        "repeatDays":[3,1],
                        "monthDayOption":null,
                        "periodicityEndDate":"2026-12-31",
                        "rank":"a0",
                        "spawnEpoch":0
                    }
                    """.trimIndent(),
                ),
                isCreate = true,
            ) as PatchValidationResult.Valid

        assertThat(result.patch.recurrence?.repeatDays).containsExactly(1, 3).inOrder()
        assertThat(result.patch.placement?.categoryUid).isEqualTo(catUid)
        assertThat(result.patch.completion?.isCompleted).isFalse()
    }

    @Test
    fun `parseUuid rejects non-canonical UUID strings`() {
        val canonical = UUID.randomUUID().toString()
        assertThat(SyncPatchValidator.parseUuid(canonical)).isEqualTo(UUID.fromString(canonical))
        assertThat(SyncPatchValidator.parseUuid("1-2-3-4-5")).isNull()
        assertThat(SyncPatchValidator.parseUuid("00000000-0000-4000-8000-00000000000")).isNull()
    }
}
