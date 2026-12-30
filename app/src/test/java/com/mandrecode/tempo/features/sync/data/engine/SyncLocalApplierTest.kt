package com.mandrecode.tempo.features.sync.data.engine

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.SyncedCategoryMembershipEntity
import com.mandrecode.tempo.core.data.entity.SyncedRecordEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.features.sync.data.diff.CategorySnapshot
import com.mandrecode.tempo.features.sync.data.diff.SyncJson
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
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import org.junit.Test

class SyncLocalApplierTest {
    private val db = FakeSyncDatabase()
    private val applier = SyncLocalApplier(db.entityDaos, db.metaDaos, db.txRunner)

    private fun taskEntity(
        id: Long,
        uid: String,
        categoryId: Long,
        title: String = uid,
        rank: String = "a0",
        sectionId: Long? = null,
        parentId: Long? = null,
        nextId: Long? = null,
    ) = TaskEntity(
        id = id,
        title = title,
        description = "",
        categoryId = categoryId,
        sectionId = sectionId,
        parentTaskId = parentId,
        nextInstanceId = nextId,
        uid = uid,
        rank = rank,
    )

    private fun categoryEnvelope(
        uid: String,
        name: String,
        version: Long = 1L,
        updatedAt: Long = 100L,
    ) = SyncRecordEnvelopeDto(
        uid = uid,
        entityType = "CATEGORY",
        version = version,
        deleted = false,
        updatedAt = updatedAt,
        payload =
            SyncJson.SNAPSHOT
                .encodeToJsonElement(
                    CategoryRecordDto.serializer(),
                    CategoryRecordDto(
                        name = name,
                        sectionsEnabled = false,
                        rank = "a0",
                        createdAt = 10L,
                        updatedAt = updatedAt,
                    ),
                ).jsonObject,
    )

    private fun sectionEnvelope(
        uid: String,
        categoryUid: String,
        name: String,
        version: Long = 1L,
        updatedAt: Long = 100L,
    ) = SyncRecordEnvelopeDto(
        uid = uid,
        entityType = "TASK_SECTION",
        version = version,
        deleted = false,
        updatedAt = updatedAt,
        payload =
            SyncJson.SNAPSHOT
                .encodeToJsonElement(
                    TaskSectionRecordDto.serializer(),
                    TaskSectionRecordDto(
                        categoryUid = categoryUid,
                        name = name,
                        rank = "a0",
                        createdAt = 10L,
                        updatedAt = updatedAt,
                    ),
                ).jsonObject,
    )

    private fun taskEnvelope(
        uid: String,
        categoryUid: String,
        title: String,
        sectionUid: String? = null,
        parentTaskUid: String? = null,
        nextInstanceUid: String? = null,
        version: Long = 1L,
        updatedAt: Long = 100L,
    ) = SyncRecordEnvelopeDto(
        uid = uid,
        entityType = "TASK",
        version = version,
        deleted = false,
        updatedAt = updatedAt,
        payload =
            SyncJson.SNAPSHOT
                .encodeToJsonElement(
                    TaskRecordDto.serializer(),
                    TaskRecordDto(
                        title = title,
                        description = "",
                        isCompleted = false,
                        categoryUid = categoryUid,
                        sectionUid = sectionUid,
                        parentTaskUid = parentTaskUid,
                        periodicityInterval = 1,
                        rank = "a0",
                        nextInstanceUid = nextInstanceUid,
                        spawnEpoch = 0,
                        createdAt = 10L,
                        updatedAt = updatedAt,
                    ),
                ).jsonObject,
    )

    private fun tombstoneEnvelope(
        uid: String,
        entityType: String,
        version: Long,
        at: Long,
    ) = SyncRecordEnvelopeDto(uid, entityType, version, deleted = true, deletedAt = at, updatedAt = at)

    private fun pullResp(
        cursor: String,
        hasMore: Boolean,
        changes: List<SyncRecordEnvelopeDto>,
        memberships: List<CategoryMembershipSummaryDto>,
    ) = SyncPullResponseDto(cursor, hasMore, "2026-12-29T10:00:00Z", changes = changes, memberships = memberships)

    @Test
    fun givenPullPageWithHierarchyAndDanglingNextLink_whenApplied_thenUsesGuardPreservesDefaultAndLinksSafely() =
        runTest {
            db.categories[1L] =
                CategoryEntity(
                    id = 1L,
                    name = "Old",
                    isDefault = true,
                    uid = "cat-1",
                    rank = "a0",
                    updatedAt = 999L,
                )
            val response =
                SyncPullResponseDto(
                    cursor = "c-final",
                    hasMore = false,
                    serverTime = "2026-12-29T10:00:00Z",
                    changes =
                        listOf(
                            taskEnvelope(
                                "sub-1",
                                "cat-1",
                                "Sub",
                                parentTaskUid = "parent-1",
                                nextInstanceUid = "missing-next",
                            ),
                            taskEnvelope(
                                "parent-1",
                                "cat-1",
                                "Parent",
                                sectionUid = "sec-1",
                                nextInstanceUid = "sub-1",
                            ),
                            sectionEnvelope("sec-1", "cat-1", "Section"),
                            categoryEnvelope("cat-1", "Renamed", version = 3L, updatedAt = 500L),
                            SyncRecordEnvelopeDto(
                                uid = "hab-1",
                                entityType = "HABIT",
                                version = 1L,
                                deleted = false,
                                updatedAt = 1L,
                            ),
                        ),
                    memberships = listOf(CategoryMembershipSummaryDto("cat-1", "OWNER", "2026-01-01T00:00:00Z")),
                )

            val effects = applier.applyPullPage("acc-1", response, nowMs = 600L)

            assertThat(db.applyGuardEnabled).isFalse()
            assertThat(db.guardActiveDuringWrites).isNotEmpty()
            assertThat(db.guardActiveDuringWrites)
                .containsExactlyElementsIn(List(db.guardActiveDuringWrites.size) { true })
            assertThat(db.categories[1L]!!.isDefault).isTrue()
            assertThat(db.categories[1L]!!.name).isEqualTo("Renamed")
            assertThat(db.categories[1L]!!.updatedAt).isEqualTo(500L)
            val parent = db.tasks.values.first { it.uid == "parent-1" }
            val sub = db.tasks.values.first { it.uid == "sub-1" }
            assertThat(sub.parentTaskId).isEqualTo(parent.id)
            assertThat(parent.nextInstanceId).isEqualTo(sub.id)
            assertThat(sub.nextInstanceId).isNull()
            assertThat(effects.upsertedTaskIds).containsExactly(parent.id, sub.id)
            assertThat(db.syncStateFlow.value!!.completedCursor).isEqualTo("c-final")
        }

    @Test
    fun givenPullPageFailureMidApply_whenApplied_thenRollsBackAtomicallyAndClearsGuard() =
        runTest {
            db.throwOnCategoryInsert = IllegalStateException("boom")
            val response =
                SyncPullResponseDto(
                    cursor = "c-bad",
                    hasMore = false,
                    serverTime = "2026-12-29T10:00:00Z",
                    changes = listOf(categoryEnvelope("cat-new", "New")),
                    memberships = listOf(CategoryMembershipSummaryDto("cat-new", "OWNER", "2026-01-01T00:00:00Z")),
                )

            val thrown = runCatching { applier.applyPullPage("acc-1", response, nowMs = 100L) }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(IllegalStateException::class.java)
            assertThat(db.categories).isEmpty()
            assertThat(db.syncStateFlow.value).isNull()
            assertThat(db.applyGuardEnabled).isFalse()
        }

    @Test
    fun givenSectionAndTaskTombstones_whenApplied_thenUnsectionsTasksAndCascadesSubtasks() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Shared", uid = "cat-1", rank = "a0")
            db.sections[10L] = TaskSectionEntity(id = 10L, categoryId = 1L, name = "Now", uid = "sec-1", rank = "a0")
            db.tasks[100L] = taskEntity(100L, "t-1", 1L, "Parent", sectionId = 10L)
            db.tasks[101L] = taskEntity(101L, "t-2", 1L, "Child", parentId = 100L)
            db.tasks[102L] = taskEntity(102L, "t-3", 1L, "Survivor", rank = "a1", sectionId = 10L, nextId = 100L)

            val response =
                pullResp(
                    cursor = "c-del",
                    hasMore = false,
                    changes =
                        listOf(
                            tombstoneEnvelope("sec-1", "TASK_SECTION", 2L, 200L),
                            tombstoneEnvelope("t-1", "TASK", 3L, 300L),
                        ),
                    memberships = listOf(CategoryMembershipSummaryDto("cat-1", "OWNER", "2026-01-01T00:00:00Z")),
                )

            val effects = applier.applyPullPage("acc-1", response, nowMs = 400L)

            assertThat(db.sections).isEmpty()
            assertThat(db.tasks.values.map { it.uid }).containsExactly("t-3")
            val survivor = db.tasks[102L]!!
            assertThat(survivor.sectionId).isNull()
            assertThat(survivor.nextInstanceId).isNull()
            assertThat(effects.deletedTasks.map { it.uid }).containsExactly("t-1", "t-2")
            assertThat(db.tombstones["sec-1" to "task_sections"]?.syncedAt).isEqualTo(200L)
            assertThat(db.tombstones["t-1" to "tasks"]?.syncedAt).isEqualTo(300L)
            assertThat(db.tombstones["t-2" to "tasks"]?.syncedAt).isEqualTo(300L)
        }

    @Test
    fun givenConcurrentLocalEditDuringPush_whenMergedResponseArrives_thenPreservesLocalEditAndAdvancesSyncedRecord() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Shared", uid = "cat-1", rank = "a0")
            db.tasks[10L] =
                TaskEntity(
                    id = 10L,
                    title = "Newer local edit",
                    description = "",
                    categoryId = 1L,
                    uid = "t-1",
                    rank = "a0",
                )
            val oldSeq = db.putPending("t-1", "tasks", "upsert").seq
            val newerSeq = db.putPending("t-1", "tasks", "upsert").seq

            val response =
                SyncPushResponseDto(
                    idempotencyKey = "k-1",
                    serverTime = "2026-12-29T10:00:00Z",
                    cursor = "c1",
                    results =
                        listOf(
                            SyncPushItemResultDto(
                                uid = "t-1",
                                entityType = "TASK",
                                status = SyncPushOutcomeDto.MERGED,
                                record = taskEnvelope("t-1", "cat-1", "Server merged", version = 4L, updatedAt = 500L),
                            ),
                        ),
                )

            applier.applyPushResponse(
                response = response,
                entries = listOf(PushedJournalEntry("t-1", "tasks", oldSeq, SyncPushOperationDto.UPSERT, 100L)),
                nowMs = 600L,
            )

            assertThat(db.tasks[10L]!!.title).isEqualTo("Newer local edit")
            assertThat(db.pendingChanges["t-1" to "tasks"]?.seq).isEqualTo(newerSeq)
            assertThat(db.syncedRecords["t-1" to "tasks"]?.serverVersion).isEqualTo(4L)
        }

    @Test
    fun givenOwnDeleteReturnsTombstonedForMovedTask_whenApplied_thenKeepsLocalPrivateTask() =
        runTest {
            db.categories[2L] = CategoryEntity(id = 2L, name = "Private", uid = "cat-priv", rank = "a1")
            db.tasks[10L] =
                TaskEntity(
                    id = 10L,
                    title = "Private now",
                    description = "",
                    categoryId = 2L,
                    uid = "t-1",
                    rank = "a0",
                )
            db.syncedRecords["t-1" to "tasks"] = SyncedRecordEntity("t-1", "tasks", 2L, "{}", 10L)
            val seq = db.putPending("t-1", "tasks", "upsert").seq

            val response =
                SyncPushResponseDto(
                    idempotencyKey = "k-del",
                    serverTime = "2026-12-29T10:00:00Z",
                    cursor = "c1",
                    results =
                        listOf(
                            SyncPushItemResultDto(
                                uid = "t-1",
                                entityType = "TASK",
                                status = SyncPushOutcomeDto.TOMBSTONED,
                                record =
                                    SyncRecordEnvelopeDto(
                                        "t-1",
                                        "TASK",
                                        3L,
                                        deleted = true,
                                        deletedAt = 500L,
                                        updatedAt = 500L,
                                    ),
                            ),
                        ),
                )

            applier.applyPushResponse(
                response = response,
                entries = listOf(PushedJournalEntry("t-1", "tasks", seq, SyncPushOperationDto.DELETE, 400L)),
                nowMs = 600L,
            )

            assertThat(db.tasks[10L]?.title).isEqualTo("Private now")
            assertThat(db.syncedRecords).doesNotContainKey("t-1" to "tasks")
            assertThat(db.tombstones).doesNotContainKey("t-1" to "tasks")
            assertThat(db.pendingChanges).isEmpty()
        }

    @Test
    fun givenPermanentAndRetryableRejections_whenApplied_thenRetiresOnlyPermanentAndFlagsForbidden() =
        runTest {
            val s1 = db.putPending("t-perm", "tasks", "upsert").seq
            val s2 = db.putPending("t-retry", "tasks", "upsert").seq
            val response =
                SyncPushResponseDto(
                    idempotencyKey = "k-rej",
                    serverTime = "2026-12-29T10:00:00Z",
                    cursor = "c1",
                    results =
                        listOf(
                            SyncPushItemResultDto(
                                uid = "t-perm",
                                entityType = "TASK",
                                status = SyncPushOutcomeDto.REJECTED,
                                error = SyncItemErrorDto("FORBIDDEN", "denied", retryable = false),
                            ),
                            SyncPushItemResultDto(
                                uid = "t-retry",
                                entityType = "TASK",
                                status = SyncPushOutcomeDto.REJECTED,
                                error = SyncItemErrorDto("SERVICE_UNAVAILABLE", "temp", retryable = true),
                            ),
                        ),
                )

            val summary =
                applier.applyPushResponse(
                    response = response,
                    entries =
                        listOf(
                            PushedJournalEntry("t-perm", "tasks", s1, SyncPushOperationDto.UPSERT, 1L),
                            PushedJournalEntry("t-retry", "tasks", s2, SyncPushOperationDto.UPSERT, 1L),
                        ),
                    nowMs = 100L,
                )

            assertThat(summary.permanentErrorCode).isEqualTo("FORBIDDEN")
            assertThat(summary.needsFollowUpPull).isTrue()
            assertThat(summary.hasRetryableItemFailure).isTrue()
            assertThat(db.pendingChanges).doesNotContainKey("t-perm" to "tasks")
            assertThat(db.pendingChanges).containsKey("t-retry" to "tasks")
        }

    @Test
    fun givenStagedFullResync_whenCommitted_thenPrunesAbsentSharedRowsPreservesUnsyncedCreatesAndLostMemberships() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "StillShared", uid = "cat-shared", rank = "a0")
            db.categories[2L] = CategoryEntity(id = 2L, name = "UnsharedNow", uid = "cat-lost", rank = "a1")
            db.categories[3L] = CategoryEntity(id = 3L, name = "LocalOnly", uid = "cat-local", rank = "a2")
            db.tasks[10L] = taskEntity(10L, "t-keep", 1L, "KeptRemote")
            db.tasks[11L] = taskEntity(11L, "t-gone", 1L, "GoneOnServer", rank = "a1")
            db.tasks[12L] = taskEntity(12L, "t-new-local", 1L, "NewLocalCreate", rank = "a2")
            db.tasks[13L] = taskEntity(13L, "t-lost", 2L, "LostCatTask")
            db.tasks[14L] = taskEntity(14L, "t-priv", 3L, "PrivateTask")

            val sharedSnap = encodeTaskSnap(db.tasks[11L]!!, "cat-shared")
            val lostSnap = encodeTaskSnap(db.tasks[13L]!!, "cat-lost")
            val lostCatSnap =
                SyncJson.SNAPSHOT.encodeToString(
                    CategorySnapshot.serializer(),
                    CategorySnapshot.fromEntity(db.categories[2L]!!),
                )
            db.memberships["cat-shared"] = SyncedCategoryMembershipEntity("cat-shared", "OWNER", "2026-01-01T00:00:00Z")
            db.memberships["cat-lost"] = SyncedCategoryMembershipEntity("cat-lost", "OWNER", "2026-01-01T00:00:00Z")
            db.syncedRecords["t-gone" to "tasks"] = SyncedRecordEntity("t-gone", "tasks", 1L, sharedSnap, 1L)
            db.syncedRecords["cat-lost" to "categories"] =
                SyncedRecordEntity("cat-lost", "categories", 1L, lostCatSnap, 1L)
            db.syncedRecords["t-lost" to "tasks"] = SyncedRecordEntity("t-lost", "tasks", 1L, lostSnap, 1L)
            db.putPending("t-gone", "tasks", "upsert")
            db.putPending("t-keep", "tasks", "upsert")

            val page1 =
                pullResp(
                    "resync-p1",
                    true,
                    listOf(categoryEnvelope("cat-shared", "StillShared")),
                    emptyList(),
                )
            val sharedMember = listOf(CategoryMembershipSummaryDto("cat-shared", "OWNER", "2026-01-01T00:00:00Z"))
            val page2 =
                pullResp(
                    "resync-final",
                    false,
                    listOf(taskEnvelope("t-keep", "cat-shared", "KeptRemote")),
                    sharedMember,
                )

            applier.stageFullResyncPage("acc-1", page1)
            assertThat(db.tasks.values.map { it.uid }).contains("t-gone")

            applier.stageFullResyncPage("acc-1", page2)
            applier.commitFullResync("acc-1", "resync-final", page2.memberships, nowMs = 900L)

            assertThat(db.tasks.values.map { it.uid }).containsExactly("t-keep", "t-new-local", "t-priv")
            assertThat(db.categories.values.map { it.uid }).doesNotContain("cat-lost")
            assertThat(db.tombstones["t-lost" to "tasks"]).isNull()
            assertThat(db.tombstones["t-gone" to "tasks"]?.syncedAt).isEqualTo(900L)
            assertThat(db.pendingChanges).doesNotContainKey("t-gone" to "tasks")
            assertThat(db.pendingChanges).doesNotContainKey("t-keep" to "tasks")
            assertThat(db.syncedRecords).doesNotContainKey("cat-lost" to "categories")
            assertThat(db.syncedRecords).doesNotContainKey("t-lost" to "tasks")
            assertThat(db.memberships.keys).containsExactly("cat-shared")
            assertThat(db.staging).isEmpty()
            assertThat(db.syncStateFlow.value!!.completedCursor).isEqualTo("resync-final")
        }

    private fun encodeTaskSnap(
        task: TaskEntity,
        categoryUid: String,
    ): String =
        SyncJson.SNAPSHOT.encodeToString(
            TaskSnapshot.serializer(),
            TaskSnapshot.fromEntity(task, categoryUid, null, null, null),
        )

    @Test
    fun givenCategoryTombstoneAndOwnDeleteOfGoneRow_whenApplied_thenCascadesAndMarksSynced() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Shared", uid = "cat-1", rank = "a0")
            db.sections[10L] = TaskSectionEntity(id = 10L, categoryId = 1L, name = "Now", uid = "sec-1", rank = "a0")
            db.tasks[100L] = taskEntity(100L, "t-1", 1L, "InCat", sectionId = 10L)
            val pull = pullResp("c-cat", false, listOf(tombstoneEnvelope("cat-1", "CATEGORY", 2L, 500L)), emptyList())

            val effects = applier.applyPullPage("acc-1", pull, nowMs = 600L)

            assertThat(db.categories).isEmpty()
            assertThat(db.sections).isEmpty()
            assertThat(db.tasks).isEmpty()
            assertThat(effects.deletedTasks.map { it.uid }).containsExactly("t-1")
            assertThat(db.tombstones["cat-1" to "categories"]?.syncedAt).isEqualTo(500L)
            assertThat(db.tombstones["sec-1" to "task_sections"]?.syncedAt).isEqualTo(500L)
            assertThat(db.tombstones["t-1" to "tasks"]?.syncedAt).isEqualTo(500L)

            val seq = db.putPending("t-gone", "tasks", "delete").seq
            val pushResp =
                SyncPushResponseDto(
                    idempotencyKey = "k-1",
                    serverTime = "2026-12-29T10:00:00Z",
                    cursor = "c-cat",
                    results =
                        listOf(
                            SyncPushItemResultDto("t-gone", "TASK", SyncPushOutcomeDto.APPLIED, record = null),
                        ),
                )
            applier.applyPushResponse(
                pushResp,
                listOf(PushedJournalEntry("t-gone", "tasks", seq, SyncPushOperationDto.DELETE, 700L)),
                nowMs = 800L,
            )
            assertThat(db.tombstones["t-gone" to "tasks"]?.syncedAt).isEqualTo(700L)
            assertThat(db.pendingChanges).isEmpty()
        }

    @Test
    fun givenUpsertLosingToServerTombstone_whenApplied_thenDeletesLocalRow() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Shared", uid = "cat-1", rank = "a0")
            db.tasks[10L] = taskEntity(10L, "t-lost", 1L)
            val seq = db.putPending("t-lost", "tasks", "upsert").seq
            val resp =
                SyncPushResponseDto(
                    idempotencyKey = "k-2",
                    serverTime = "2026-12-29T10:00:00Z",
                    cursor = "c1",
                    results =
                        listOf(
                            SyncPushItemResultDto(
                                "t-lost",
                                "TASK",
                                SyncPushOutcomeDto.TOMBSTONED,
                                record = tombstoneEnvelope("t-lost", "TASK", 5L, 900L),
                            ),
                        ),
                )

            applier.applyPushResponse(
                resp,
                listOf(PushedJournalEntry("t-lost", "tasks", seq, SyncPushOperationDto.UPSERT, 100L)),
                nowMs = 950L,
            )

            assertThat(db.tasks).isEmpty()
            assertThat(db.tombstones["t-lost" to "tasks"]?.syncedAt).isEqualTo(900L)
            assertThat(db.pendingChanges).isEmpty()
        }

    @Test
    fun givenTaskEnvelopeWithRichFields_whenApplied_thenParsesEnumsAndDates() =
        runTest {
            val payload =
                SyncJson.SNAPSHOT
                    .encodeToJsonElement(
                        TaskRecordDto.serializer(),
                        TaskRecordDto(
                            title = "Rich",
                            description = "D",
                            isCompleted = true,
                            completedAt = "2026-12-29T09:00",
                            categoryUid = "cat-1",
                            priority = "HIGH",
                            reminderDate = "2026-12-30T08:00",
                            periodicity = "WEEKLY",
                            periodicityInterval = 2,
                            repeatDays = listOf(1, 5),
                            monthDayOption = "LAST_DAY",
                            periodicityEndDate = "2027-01-31",
                            rank = "a0",
                            spawnEpoch = 2,
                            createdAt = 10L,
                            updatedAt = 20L,
                        ),
                    ).jsonObject
            val resp =
                pullResp(
                    "c-rich",
                    false,
                    listOf(
                        categoryEnvelope("cat-1", "Shared"),
                        SyncRecordEnvelopeDto(
                            "t-rich",
                            "TASK",
                            1L,
                            deleted = false,
                            updatedAt = 20L,
                            payload = payload,
                        ),
                    ),
                    listOf(CategoryMembershipSummaryDto("cat-1", "OWNER", "2026-01-01T00:00:00Z")),
                )

            applier.applyPullPage("acc-1", resp, nowMs = 30L)
            val saved = db.tasks.values.single()
            assertThat(saved.priority?.name).isEqualTo("HIGH")
            assertThat(saved.periodicity?.name).isEqualTo("WEEKLY")
            assertThat(saved.monthDayOption?.name).isEqualTo("LAST_DAY")
            assertThat(saved.repeatDays?.map { it.value }).containsExactly(1, 5)
            assertThat(saved.spawnEpoch).isEqualTo(2)
        }

    @Test
    fun givenPagedPullAndExistingSectionUpdate_whenApplied_thenTracksPendingCursorAndUpdatesSection() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Shared", uid = "cat-1", rank = "a0")
            db.sections[5L] = TaskSectionEntity(id = 5L, categoryId = 1L, name = "Old", uid = "sec-1", rank = "a0")
            val page =
                pullResp(
                    "c-mid",
                    hasMore = true,
                    changes =
                        listOf(
                            sectionEnvelope("sec-1", "cat-1", "Renamed", version = 2L),
                            SyncRecordEnvelopeDto(
                                "t-absent",
                                "TASK",
                                2L,
                                deleted = true,
                                deletedAt = 10L,
                                updatedAt = 10L,
                            ),
                        ),
                    memberships = emptyList(),
                )

            applier.applyPullPage("acc-1", page, nowMs = 50L)

            assertThat(db.sections[5L]?.name).isEqualTo("Renamed")
            assertThat(db.tombstones["t-absent" to "tasks"]?.syncedAt).isEqualTo(10L)
            assertThat(db.syncStateFlow.value?.completedCursor).isNull()
            assertThat(db.syncStateFlow.value?.pendingPullCursor).isEqualTo("c-mid")
        }

    @Test
    fun givenOwnDeleteForCategoryAndSection_whenApplied_thenHandlesLocalPresenceWithoutCrashing() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Priv", uid = "cat-1", rank = "a0")
            db.sections[2L] = TaskSectionEntity(id = 2L, categoryId = 1L, name = "Sec", uid = "sec-1", rank = "a0")
            val resp =
                SyncPushResponseDto(
                    idempotencyKey = "k-own",
                    serverTime = "2026-12-29T10:00:00Z",
                    cursor = "c1",
                    results =
                        listOf(
                            SyncPushItemResultDto("cat-1", "CATEGORY", SyncPushOutcomeDto.TOMBSTONED),
                            SyncPushItemResultDto("sec-1", "TASK_SECTION", SyncPushOutcomeDto.TOMBSTONED),
                            SyncPushItemResultDto("sec-gone", "TASK_SECTION", SyncPushOutcomeDto.TOMBSTONED),
                        ),
                )

            applier.applyPushResponse(
                resp,
                listOf(
                    PushedJournalEntry("cat-1", "categories", 1L, SyncPushOperationDto.DELETE, 5L),
                    PushedJournalEntry("sec-1", "task_sections", 2L, SyncPushOperationDto.DELETE, 5L),
                    PushedJournalEntry("sec-gone", "task_sections", 3L, SyncPushOperationDto.DELETE, 5L),
                ),
                nowMs = 10L,
            )

            assertThat(db.categories).containsKey(1L)
            assertThat(db.sections).containsKey(2L)
            assertThat(db.tombstones["sec-gone" to "task_sections"]?.syncedAt).isEqualTo(5L)
        }
}
