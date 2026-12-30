package com.mandrecode.tempo.features.sync.data.engine

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.SyncedCategoryMembershipEntity
import com.mandrecode.tempo.core.data.entity.SyncedRecordEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.features.sync.data.diff.SyncJson
import com.mandrecode.tempo.features.sync.data.diff.TaskSectionSnapshot
import com.mandrecode.tempo.features.sync.data.diff.TaskSnapshot
import com.mandrecode.tempo.features.sync.data.remote.CategoryMembershipSummaryDto
import com.mandrecode.tempo.features.sync.data.remote.CategoryRecordDto
import com.mandrecode.tempo.features.sync.data.remote.SyncItemErrorDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPullResponseDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushItemResultDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushOperationDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushOutcomeDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushResponseDto
import com.mandrecode.tempo.features.sync.data.remote.SyncRecordEnvelopeDto
import com.mandrecode.tempo.features.sync.data.remote.TaskRecordDto
import com.mandrecode.tempo.features.sync.data.remote.TaskSectionRecordDto
import io.mockk.coVerify
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Test

class SyncLocalApplierEdgeCasesTest {
    private val db = FakeSyncDatabase()
    private val applier = SyncLocalApplier(db.entityDaos, db.metaDaos, db.txRunner)

    private fun categoryEnvelope(
        uid: String,
        name: String,
    ) = SyncRecordEnvelopeDto(
        uid = uid,
        entityType = "CATEGORY",
        version = 1L,
        deleted = false,
        updatedAt = 100L,
        payload =
            SyncJson.SNAPSHOT
                .encodeToJsonElement(
                    CategoryRecordDto.serializer(),
                    CategoryRecordDto(
                        name = name,
                        sectionsEnabled = false,
                        rank = "a0",
                        createdAt = 10L,
                        updatedAt = 100L,
                    ),
                ).jsonObject,
    )

    private fun sectionEnvelope(
        uid: String,
        categoryUid: String,
        name: String,
    ) = SyncRecordEnvelopeDto(
        uid = uid,
        entityType = "TASK_SECTION",
        version = 1L,
        deleted = false,
        updatedAt = 100L,
        payload =
            SyncJson.SNAPSHOT
                .encodeToJsonElement(
                    TaskSectionRecordDto.serializer(),
                    TaskSectionRecordDto(
                        categoryUid = categoryUid,
                        name = name,
                        rank = "a0",
                        createdAt = 10L,
                        updatedAt = 100L,
                    ),
                ).jsonObject,
    )

    private fun taskEnvelope(
        uid: String,
        categoryUid: String,
        title: String,
        parentTaskUid: String? = null,
    ) = SyncRecordEnvelopeDto(
        uid = uid,
        entityType = "TASK",
        version = 1L,
        deleted = false,
        updatedAt = 100L,
        payload =
            SyncJson.SNAPSHOT
                .encodeToJsonElement(
                    TaskRecordDto.serializer(),
                    TaskRecordDto(
                        title = title,
                        description = "",
                        isCompleted = false,
                        categoryUid = categoryUid,
                        parentTaskUid = parentTaskUid,
                        periodicityInterval = 1,
                        rank = "a0",
                        spawnEpoch = 0,
                        createdAt = 10L,
                        updatedAt = 100L,
                    ),
                ).jsonObject,
    )

    private fun pullResp(
        cursor: String,
        changes: List<SyncRecordEnvelopeDto>,
        memberships: List<CategoryMembershipSummaryDto>,
    ) = SyncPullResponseDto(cursor, false, "2026-12-29T10:00:00Z", changes = changes, memberships = memberships)

    @Test
    fun givenMissingParentsMalformedPayloadAndCyclicTasks_whenApplied_thenSkipsOrphansAndResolvesSafely() =
        runTest {
            val badPayload = buildJsonObject { put("bad", true) }
            val page =
                pullResp(
                    "c-edge",
                    listOf(
                        sectionEnvelope("sec-orphan", "missing-cat", "Orphan"),
                        taskEnvelope("t-orphan", "missing-cat", "OrphanTask"),
                        SyncRecordEnvelopeDto(
                            "t-bad",
                            "TASK",
                            1L,
                            deleted = false,
                            updatedAt = 1L,
                            payload = badPayload,
                        ),
                        categoryEnvelope("cat-1", "Shared"),
                        taskEnvelope("t-cyc-a", "cat-1", "A", parentTaskUid = "t-cyc-b"),
                        taskEnvelope("t-cyc-b", "cat-1", "B", parentTaskUid = "t-cyc-a"),
                    ),
                    listOf(CategoryMembershipSummaryDto("cat-1", "OWNER", "2026-01-01T00:00:00Z")),
                )

            applier.applyPullPage("acc-1", page, nowMs = 50L)

            assertThat(db.sections).isEmpty()
            assertThat(db.tasks.values.map { it.uid }).containsExactly("t-cyc-a", "t-cyc-b")
        }

    @Test
    fun givenPushResultsWithNullEntriesAndLostSectionMembership_whenApplied_thenHandlesAllEdgeBranches() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Lost", uid = "cat-lost", rank = "a0")
            db.sections[2L] =
                TaskSectionEntity(id = 2L, categoryId = 1L, name = "LostSec", uid = "sec-lost", rank = "a0")
            db.memberships["cat-lost"] = SyncedCategoryMembershipEntity("cat-lost", "OWNER", "2026-01-01T00:00:00Z")
            val secSnap =
                SyncJson.SNAPSHOT.encodeToString(
                    TaskSectionSnapshot.serializer(),
                    TaskSectionSnapshot(categoryUid = "cat-lost", name = "LostSec", rank = "a0", createdAt = 1L),
                )
            db.syncedRecords["sec-lost" to "task_sections"] =
                SyncedRecordEntity("sec-lost", "task_sections", 1L, secSnap, 1L)

            val resp =
                SyncPushResponseDto(
                    idempotencyKey = "k-edge",
                    serverTime = "2026-12-29T10:00:00Z",
                    cursor = "c-edge",
                    results =
                        listOf(
                            SyncPushItemResultDto(
                                "t-live",
                                "TASK",
                                SyncPushOutcomeDto.APPLIED,
                                record = taskEnvelope("t-live", "cat-lost", "Live"),
                            ),
                            SyncPushItemResultDto("t-unk", "HABIT", SyncPushOutcomeDto.APPLIED),
                            SyncPushItemResultDto(
                                "t-perm-no-seq",
                                "TASK",
                                SyncPushOutcomeDto.REJECTED,
                                error = SyncItemErrorDto("VALIDATION_FAILED", "bad", retryable = false),
                            ),
                        ),
                )
            val summary = applier.applyPushResponse(resp, entries = emptyList(), nowMs = 100L)
            assertThat(summary.appliedCount).isEqualTo(2)
            assertThat(summary.permanentErrorCode).isEqualTo("VALIDATION_FAILED")

            applier.applyPullPage("acc-1", pullResp("c-lost", emptyList(), emptyList()), nowMs = 120L)
            assertThat(db.sections).doesNotContainKey(2L)
            assertThat(db.categories).doesNotContainKey(1L)
            assertThat(db.tombstones).isEmpty()
            assertThat(db.syncedRecords).doesNotContainKey("sec-lost" to "task_sections")
            coVerify { db.tombstoneDao.deleteByKeys("tasks", listOf("t-live")) }
            coVerify { db.tombstoneDao.deleteByKeys("task_sections", listOf("sec-lost")) }
            coVerify { db.tombstoneDao.deleteByKeys("categories", listOf("cat-lost")) }
            coVerify(exactly = 0) { db.tombstoneDao.upsert(any()) }
        }

    @Test
    fun givenRemoteUpdatesWithDifferentCreatedAt_whenApplied_thenPreservesLocalCreatedAt() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "C", uid = "cat-1", rank = "a0", createdAt = 111L)
            db.sections[2L] =
                TaskSectionEntity(id = 2L, categoryId = 1L, name = "S", uid = "sec-1", rank = "a0", createdAt = 222L)
            db.tasks[3L] =
                TaskEntity(
                    id = 3L,
                    title = "T",
                    description = "",
                    categoryId = 1L,
                    uid = "t-1",
                    rank = "a0",
                    createdAt = 333L,
                )
            val page =
                pullResp(
                    "c-created",
                    listOf(
                        categoryEnvelope("cat-1", "C2"),
                        sectionEnvelope("sec-1", "cat-1", "S2"),
                        taskEnvelope("t-1", "cat-1", "T2"),
                    ),
                    listOf(CategoryMembershipSummaryDto("cat-1", "OWNER", "2026-01-01T00:00:00Z")),
                )

            applier.applyPullPage("acc-1", page, nowMs = 500L)

            assertThat(db.categories[1L]?.createdAt).isEqualTo(111L)
            assertThat(db.sections[2L]?.createdAt).isEqualTo(222L)
            assertThat(db.tasks[3L]?.createdAt).isEqualTo(333L)
        }

    @Test
    fun givenDefaultCategoryDeletedRemotely_whenApplied_thenPromotesInboxFallbackDefault() =
        runTest {
            db.categories[1L] =
                CategoryEntity(id = 1L, name = "DefaultShared", isDefault = true, uid = "cat-def", rank = "a0")
            db.categories[2L] =
                CategoryEntity(id = 2L, name = "Inbox", isDefault = false, uid = DEFAULT_INBOX_UID, rank = "a1")
            val tombstone =
                SyncRecordEnvelopeDto("cat-def", "CATEGORY", 2L, deleted = true, deletedAt = 200L, updatedAt = 200L)

            applier.applyPullPage("acc-1", pullResp("c-def", listOf(tombstone), emptyList()), nowMs = 300L)

            assertThat(db.categories).doesNotContainKey(1L)
            assertThat(db.categories[2L]?.isDefault).isTrue()
        }

    @Test
    fun givenTombstonedUpsertWithNewerPendingAndConflictRejection_whenApplied_thenClearsStaleAndPulls() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Shared", uid = "cat-1", rank = "a0")
            db.tasks[10L] =
                TaskEntity(id = 10L, title = "Local", description = "", categoryId = 1L, uid = "t-del", rank = "a0")
            val oldSeq = db.putPending("t-del", "tasks", "upsert").seq
            db.putPending("t-del", "tasks", "upsert")
            val conflictSeq = db.putPending("t-conf", "tasks", "upsert").seq
            val resp =
                SyncPushResponseDto(
                    idempotencyKey = "k-tomb",
                    serverTime = "2026-12-29T10:00:00Z",
                    cursor = "c1",
                    results =
                        listOf(
                            SyncPushItemResultDto(
                                "t-del",
                                "TASK",
                                SyncPushOutcomeDto.TOMBSTONED,
                                record =
                                    SyncRecordEnvelopeDto(
                                        "t-del",
                                        "TASK",
                                        5L,
                                        deleted = true,
                                        deletedAt = 400L,
                                        updatedAt = 400L,
                                    ),
                            ),
                            SyncPushItemResultDto(
                                "t-conf",
                                "TASK",
                                SyncPushOutcomeDto.REJECTED,
                                error = SyncItemErrorDto("CONFLICT", "conflict", retryable = false),
                            ),
                        ),
                )

            val summary =
                applier.applyPushResponse(
                    resp,
                    listOf(
                        PushedJournalEntry("t-del", "tasks", oldSeq, SyncPushOperationDto.UPSERT, 100L),
                        PushedJournalEntry("t-conf", "tasks", conflictSeq, SyncPushOperationDto.UPSERT, 100L),
                    ),
                    nowMs = 500L,
                )

            assertThat(db.tasks).isEmpty()
            assertThat(db.pendingChanges).doesNotContainKey("t-del" to "tasks")
            assertThat(db.pendingChanges).doesNotContainKey("t-conf" to "tasks")
            assertThat(summary.needsFollowUpPull).isTrue()
        }

    @Test
    fun givenStagedFullResyncDelete_whenCommitted_thenKeepsServerDeletedAtInsteadOfNow() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Shared", uid = "cat-1", rank = "a0")
            db.tasks[1L] =
                TaskEntity(id = 1L, title = "Gone", description = "", categoryId = 1L, uid = "t-gone", rank = "a0")
            db.memberships["cat-1"] = SyncedCategoryMembershipEntity("cat-1", "OWNER", "2026-01-01T00:00:00Z")
            db.syncedRecords["t-gone" to "tasks"] = SyncedRecordEntity("t-gone", "tasks", 1L, "{}", 1L)
            db.putPending("t-gone", "tasks", "upsert")
            val serverDeletedAt = 123L
            val page =
                pullResp(
                    "c-resync",
                    listOf(
                        categoryEnvelope("cat-1", "Shared"),
                        SyncRecordEnvelopeDto(
                            "t-gone",
                            "TASK",
                            2L,
                            deleted = true,
                            deletedAt = serverDeletedAt,
                            updatedAt = serverDeletedAt,
                        ),
                    ),
                    listOf(CategoryMembershipSummaryDto("cat-1", "OWNER", "2026-01-01T00:00:00Z")),
                )

            applier.stageFullResyncPage("acc-1", page)
            applier.commitFullResync("acc-1", "c-resync", page.memberships, nowMs = 999L)

            assertThat(db.tombstones["t-gone" to "tasks"]?.syncedAt).isEqualTo(serverDeletedAt)
            assertThat(db.pendingChanges).doesNotContainKey("t-gone" to "tasks")
        }

    @Test
    fun givenStagedCategoryDeleteCascadingChild_whenCommitted_thenKeepsCategoryDeletedAtOnChild() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Cat", uid = "cat-del", rank = "a0")
            db.tasks[1L] =
                TaskEntity(id = 1L, title = "Child", description = "", categoryId = 1L, uid = "t-child", rank = "a0")
            db.memberships["cat-del"] = SyncedCategoryMembershipEntity("cat-del", "OWNER", "2026-01-01T00:00:00Z")
            val childSnap =
                SyncJson.SNAPSHOT.encodeToString(
                    TaskSnapshot.serializer(),
                    TaskSnapshot.fromEntity(db.tasks[1L]!!, "cat-del", null, null, null),
                )
            db.syncedRecords["cat-del" to "categories"] = SyncedRecordEntity("cat-del", "categories", 1L, "{}", 1L)
            db.syncedRecords["t-child" to "tasks"] = SyncedRecordEntity("t-child", "tasks", 1L, childSnap, 1L)
            db.putPending("t-child", "tasks", "upsert")
            val catDeletedAt = 456L
            val page =
                pullResp(
                    "c-cat-resync",
                    listOf(
                        SyncRecordEnvelopeDto(
                            "cat-del",
                            "CATEGORY",
                            2L,
                            deleted = true,
                            deletedAt = catDeletedAt,
                            updatedAt = catDeletedAt,
                        ),
                    ),
                    listOf(CategoryMembershipSummaryDto("cat-del", "OWNER", "2026-01-01T00:00:00Z")),
                )

            applier.stageFullResyncPage("acc-1", page)
            applier.commitFullResync("acc-1", "c-cat-resync", page.memberships, nowMs = 999L)

            assertThat(db.tombstones["t-child" to "tasks"]?.syncedAt).isEqualTo(catDeletedAt)
            assertThat(db.pendingChanges).doesNotContainKey("t-child" to "tasks")
        }

    @Test
    fun givenNonOwnerCategory_whenPulledWithNewRank_thenPreservesLocalRankWhileUpdatingName() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Old", uid = "cat-ed", rank = "a5")
            db.memberships["cat-ed"] = SyncedCategoryMembershipEntity("cat-ed", "EDITOR", "2026-01-01T00:00:00Z")
            val payload =
                SyncJson.SNAPSHOT
                    .encodeToJsonElement(
                        CategoryRecordDto.serializer(),
                        CategoryRecordDto(
                            name = "Renamed",
                            color = null,
                            icon = null,
                            sectionsEnabled = false,
                            rank = "a0",
                            createdAt = 1L,
                            updatedAt = 200L,
                        ),
                    ).let { it as kotlinx.serialization.json.JsonObject }
            val env =
                SyncRecordEnvelopeDto(
                    uid = "cat-ed",
                    entityType = "CATEGORY",
                    version = 2L,
                    deleted = false,
                    updatedAt = 200L,
                    payload = payload,
                )

            applier.applyPullPage(
                "acc-1",
                pullResp(
                    "c-rank",
                    listOf(env),
                    listOf(CategoryMembershipSummaryDto("cat-ed", "EDITOR", "2026-01-01T00:00:00Z")),
                ),
                nowMs = 200L,
            )

            assertThat(db.categories[1L]?.name).isEqualTo("Renamed")
            assertThat(db.categories[1L]?.rank).isEqualTo("a5")
        }
}
