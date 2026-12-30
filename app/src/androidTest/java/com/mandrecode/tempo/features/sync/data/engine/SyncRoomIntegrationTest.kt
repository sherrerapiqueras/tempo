package com.mandrecode.tempo.features.sync.data.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.SyncedCategoryMembershipEntity
import com.mandrecode.tempo.core.data.entity.SyncedRecordEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.data.local.InMemoryTempoDatabaseRule
import com.mandrecode.tempo.core.di.SyncModule
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.AuthenticatedRequest
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAuthenticatedExecutor
import com.mandrecode.tempo.features.sync.data.diff.SyncJson
import com.mandrecode.tempo.features.sync.data.diff.TaskSnapshot
import com.mandrecode.tempo.features.sync.data.remote.CategoryMembershipSummaryDto
import com.mandrecode.tempo.features.sync.data.remote.CategoryRecordDto
import com.mandrecode.tempo.features.sync.data.remote.SyncApiClient
import com.mandrecode.tempo.features.sync.data.remote.SyncApiError
import com.mandrecode.tempo.features.sync.data.remote.SyncApiResult
import com.mandrecode.tempo.features.sync.data.remote.SyncPullResponseDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushItemResultDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushOperationDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushOutcomeDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushRequestDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushResponseDto
import com.mandrecode.tempo.features.sync.data.remote.SyncRecordEnvelopeDto
import com.mandrecode.tempo.features.sync.data.remote.TaskRecordDto
import com.mandrecode.tempo.features.sync.data.remote.TaskSectionRecordDto
import com.mandrecode.tempo.features.sync.domain.model.SyncRunResult
import com.mandrecode.tempo.features.sync.domain.model.SyncTrigger
import com.mandrecode.tempo.features.sync.domain.repository.SyncScheduler
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Clock
import kotlin.time.Instant

/** End-to-end sync engine tests backed by real Room SQLite and identity/journal triggers (#294). */
@RunWith(AndroidJUnit4::class)
class SyncRoomIntegrationTest {
    @get:Rule
    val databaseRule = InMemoryTempoDatabaseRule()

    private val database get() = databaseRule.database
    private lateinit var apiClient: SyncApiClient
    private lateinit var engine: SyncEngineImpl
    private var nowMs = 10_000L

    private val accountFlow = MutableStateFlow<CloudAccount?>(CloudAccount("acc-1", "dev-1"))
    private val authExecutor =
        object : CloudAuthenticatedExecutor {
            override suspend fun <T> executeAuthenticated(block: AuthenticatedRequest<T>): CloudResult<T> = block("tok-1")
        }

    @Before
    fun setUp() {
        apiClient = mockk(relaxed = true)
        val accountRepo = mockk<CloudAccountRepository> { every { currentAccount } returns accountFlow }
        val entityDaos =
            SyncEntityDaos(
                database.categoryDao(),
                database.taskSectionDao(),
                database.taskDao(),
                database.tombstoneDao(),
            )
        val metaDaos =
            SyncMetaDaos(
                database.syncStateDao(),
                database.syncedCategoryMembershipDao(),
                database.syncedRecordDao(),
                database.pendingChangeDao(),
                database.syncInFlightBatchDao(),
                database.syncFullResyncStagingDao(),
                database.syncApplyGuardDao(),
            )
        val txRunner = SyncModule.provideSyncTransactionRunner(database)
        val applier = SyncLocalApplier(entityDaos, metaDaos, txRunner)
        val clock =
            object : Clock {
                override fun now(): Instant = Instant.fromEpochMilliseconds(nowMs)
            }
        engine =
            SyncEngineImpl(
                syncApiClient = apiClient,
                authExecutor = authExecutor,
                cloudAccountRepository = accountRepo,
                localApplier = applier,
                metaDaos = metaDaos,
                sideEffectNotifier = mockk(relaxed = true),
                syncScheduler = mockk<SyncScheduler>(relaxed = true),
                featureFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to true),
                baseUrl = "https://api.example.com",
                clock = clock,
            )
    }

    @Test
    fun localCreateAndEdit_pushApplied_updatesSyncedRecordsWithoutJournalEcho() =
        runTest {
            val catId =
                database.categoryDao().insertCategory(
                    CategoryEntity(name = "Shared", uid = "cat-1", rank = "a0", createdAt = 100L, updatedAt = 100L),
                )
            database.taskDao().insertTask(
                TaskEntity(
                    title = "Write integration test",
                    description = "Real SQLite",
                    categoryId = catId,
                    uid = "t-1",
                    rank = "a0",
                    createdAt = 100L,
                    updatedAt = 200L,
                ),
            )
            var capturedRequest: SyncPushRequestDto? = null
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns
                SyncApiResult.Success(pullResp("c1", changes = emptyList(), memberships = listOf(owner("cat-1"))))
            coEvery { apiClient.pushRaw(any(), any()) } answers {
                val req = SyncJson.PUSH_WIRE.decodeFromString(SyncPushRequestDto.serializer(), secondArg())
                capturedRequest = req
                val res =
                    SyncPushItemResultDto(
                        uid = "t-1",
                        entityType = "TASK",
                        status = SyncPushOutcomeDto.APPLIED,
                        record = taskEnv("t-1", "cat-1", "Write integration test", version = 1L, updatedAt = 200L),
                    )
                SyncApiResult.Success(SyncPushResponseDto(req.idempotencyKey, "2026-12-29T10:00:00Z", "c1", listOf(res)))
            }

            assertThat(engine.syncNow(SyncTrigger.MANUAL)).isEqualTo(SyncRunResult.Success)
            assertThat(capturedRequest?.mutations).hasSize(1)
            assertThat(capturedRequest?.mutations?.single()?.uid).isEqualTo("t-1")
            assertThat(database.syncedRecordDao().get("t-1", "tasks")?.serverVersion).isEqualTo(1L)
            assertThat(database.pendingChangeDao().getAll()).isEmpty()
        }

    @Test
    fun remotePullUpdate_withDifferentCreatedAtAndOlderUpdatedAt_preservesCreatedAtWithoutEcho() =
        runTest {
            val catId =
                database.categoryDao().insertCategory(
                    CategoryEntity(name = "OldCat", uid = "cat-1", rank = "a0", createdAt = 5_000L, updatedAt = 9_000L),
                )
            database.taskSectionDao().insertSection(
                TaskSectionEntity(
                    categoryId = catId,
                    name = "OldSec",
                    uid = "sec-1",
                    rank = "a0",
                    createdAt = 5_000L,
                    updatedAt = 9_000L,
                ),
            )
            database.taskDao().insertTask(
                TaskEntity(
                    title = "OldTask",
                    description = "",
                    categoryId = catId,
                    uid = "t-1",
                    rank = "a0",
                    createdAt = 5_000L,
                    updatedAt = 9_000L,
                ),
            )
            database.pendingChangeDao().deleteByKeys("categories", listOf("cat-1"))
            database.pendingChangeDao().deleteByKeys("task_sections", listOf("sec-1"))
            database.pendingChangeDao().deleteByKeys("tasks", listOf("t-1"))
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns
                SyncApiResult.Success(
                    pullResp(
                        "c1",
                        changes =
                            listOf(
                                catEnv("cat-1", "NewCat", createdAt = 1_000L, updatedAt = 6_000L),
                                secEnv("sec-1", "cat-1", "NewSec", createdAt = 1_000L, updatedAt = 6_000L),
                                taskEnv("t-1", "cat-1", "NewTask", createdAt = 1_000L, updatedAt = 6_000L),
                            ),
                        memberships = listOf(owner("cat-1")),
                    ),
                )

            assertThat(engine.syncNow(SyncTrigger.PERIODIC)).isEqualTo(SyncRunResult.Success)
            val cat = database.categoryDao().getCategoryByUid("cat-1")!!
            val sec = database.taskSectionDao().getSectionByUid("sec-1")!!
            val task = database.taskDao().getTaskByUid("t-1")!!
            assertThat(cat.createdAt).isEqualTo(5_000L)
            assertThat(cat.updatedAt).isEqualTo(6_000L)
            assertThat(cat.name).isEqualTo("NewCat")
            assertThat(sec.createdAt).isEqualTo(5_000L)
            assertThat(sec.updatedAt).isEqualTo(6_000L)
            assertThat(task.createdAt).isEqualTo(5_000L)
            assertThat(task.updatedAt).isEqualTo(6_000L)
            assertThat(database.pendingChangeDao().getAll()).isEmpty()
        }

    @Test
    fun concurrentLocalEditDuringPush_mergedResponse_preservesNewerEditAndConvergesOnNextSync() =
        runTest {
            val catId =
                database.categoryDao().insertCategory(
                    CategoryEntity(name = "Shared", uid = "cat-1", rank = "a0", createdAt = 100L, updatedAt = 100L),
                )
            val taskId =
                database.taskDao().insertTask(
                    TaskEntity(
                        title = "First edit",
                        description = "",
                        categoryId = catId,
                        uid = "t-1",
                        rank = "a0",
                        createdAt = 100L,
                        updatedAt = 200L,
                    ),
                )
            database
                .syncedCategoryMembershipDao()
                .replaceAll(listOf(SyncedCategoryMembershipEntity("cat-1", "OWNER", "2026-01-01T00:00:00Z")))
            database.pendingChangeDao().deleteByKeys("categories", listOf("cat-1"))
            val pushed = mutableListOf<SyncPushRequestDto>()
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns
                SyncApiResult.Success(pullResp("c1", changes = emptyList(), memberships = listOf(owner("cat-1"))))
            coEvery { apiClient.pushRaw(any(), any()) } coAnswers {
                val req = SyncJson.PUSH_WIRE.decodeFromString(SyncPushRequestDto.serializer(), secondArg())
                pushed += req
                val isFirst = pushed.size == 1
                if (isFirst) {
                    val current = database.taskDao().getTaskById(taskId)!!
                    database.taskDao().updateTask(current.copy(title = "Concurrent local edit"))
                }
                val title = if (isFirst) "Server merged" else "Concurrent local edit"
                val version = if (isFirst) 2L else 3L
                val status = if (isFirst) SyncPushOutcomeDto.MERGED else SyncPushOutcomeDto.APPLIED
                val res = SyncPushItemResultDto("t-1", "TASK", status, taskEnv("t-1", "cat-1", title, version = version))
                SyncApiResult.Success(SyncPushResponseDto(req.idempotencyKey, "2026-12-29T10:00:00Z", "c1", listOf(res)))
            }

            assertThat(engine.syncNow(SyncTrigger.LOCAL_CHANGE)).isEqualTo(SyncRunResult.Success)
            assertThat(pushed).hasSize(2)
            assertThat(pushed[0].mutations.single().baseVersion).isEqualTo(0L)
            assertThat(pushed[1].mutations.single().baseVersion).isEqualTo(2L)
            assertThat(database.taskDao().getTaskById(taskId)?.title).isEqualTo("Concurrent local edit")
            assertThat(database.syncedRecordDao().get("t-1", "tasks")?.serverVersion).isEqualTo(3L)
            assertThat(database.pendingChangeDao().getAll()).isEmpty()
        }

    @Test
    fun remoteTombstones_cascadeSubtasksUnsectionTasksPromoteDefaultAndStampSyncedTombstones() =
        runTest {
            val defCatId =
                database.categoryDao().insertCategory(
                    CategoryEntity(name = "DefShared", isDefault = true, uid = "cat-def", rank = "a0", createdAt = 10L, updatedAt = 10L),
                )
            database.categoryDao().insertCategory(
                CategoryEntity(name = "Inbox", isDefault = false, uid = DEFAULT_INBOX_UID, rank = "a1", createdAt = 10L, updatedAt = 10L),
            )
            val secCatId =
                database.categoryDao().insertCategory(
                    CategoryEntity(name = "Work", uid = "cat-work", rank = "a2", createdAt = 10L, updatedAt = 10L),
                )
            val secId =
                database.taskSectionDao().insertSection(
                    TaskSectionEntity(categoryId = secCatId, name = "Now", uid = "sec-1", rank = "a0", createdAt = 10L, updatedAt = 10L),
                )
            val parentId =
                database.taskDao().insertTask(
                    TaskEntity(title = "P", description = "", categoryId = secCatId, sectionId = secId, uid = "t-p", rank = "a0"),
                )
            database.taskDao().insertTask(
                TaskEntity(title = "Sub", description = "", categoryId = secCatId, parentTaskId = parentId, uid = "t-sub", rank = "a0"),
            )
            database.taskDao().insertTask(
                TaskEntity(
                    title = "Surv",
                    description = "",
                    categoryId = secCatId,
                    sectionId = secId,
                    nextInstanceId = parentId,
                    uid = "t-s",
                    rank = "a1",
                ),
            )
            database.taskDao().insertTask(
                TaskEntity(title = "InDef", description = "", categoryId = defCatId, uid = "t-def", rank = "a0"),
            )
            database.pendingChangeDao().deleteByKeys("tasks", listOf("t-s"))
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns
                SyncApiResult.Success(
                    pullResp(
                        "c-del",
                        changes =
                            listOf(
                                SyncRecordEnvelopeDto("sec-1", "TASK_SECTION", 2L, deleted = true, deletedAt = 300L, updatedAt = 300L),
                                SyncRecordEnvelopeDto("t-p", "TASK", 2L, deleted = true, deletedAt = 400L, updatedAt = 400L),
                                SyncRecordEnvelopeDto("cat-def", "CATEGORY", 2L, deleted = true, deletedAt = 500L, updatedAt = 500L),
                            ),
                        memberships = listOf(owner("cat-work")),
                    ),
                )

            assertThat(engine.syncNow(SyncTrigger.PERIODIC)).isEqualTo(SyncRunResult.Success)
            val survivor = database.taskDao().getTaskByUid("t-s")!!
            assertThat(survivor.sectionId).isNull()
            assertThat(survivor.nextInstanceId).isNull()
            assertThat(database.taskDao().getTaskByUid("t-sub")).isNull()
            assertThat(database.categoryDao().getCategoryByUid(DEFAULT_INBOX_UID)?.isDefault).isTrue()
            assertThat(database.tombstoneDao().get("t-p", "tasks")?.syncedAt).isEqualTo(400L)
            assertThat(database.tombstoneDao().get("t-sub", "tasks")?.syncedAt).isEqualTo(400L)
            assertThat(database.tombstoneDao().get("cat-def", "categories")?.syncedAt).isEqualTo(500L)
            assertThat(database.tombstoneDao().get("t-def", "tasks")?.syncedAt).isEqualTo(500L)
            assertThat(database.syncedRecordDao().getAll()).isEmpty()
        }

    @Test
    fun movingSyncedTaskToPrivateCategory_emitsDeleteAndKeepsLocalPrivateRows() =
        runTest {
            val sharedId = database.categoryDao().insertCategory(CategoryEntity(name = "Shared", uid = "cat-shared", rank = "a0"))
            val privId = database.categoryDao().insertCategory(CategoryEntity(name = "Private", uid = "cat-priv", rank = "a1"))
            val pId =
                database.taskDao().insertTask(TaskEntity(title = "P", description = "", categoryId = sharedId, uid = "t-p", rank = "a0"))
            val cId =
                database
                    .taskDao()
                    .insertTask(
                        TaskEntity(title = "C", description = "", categoryId = sharedId, parentTaskId = pId, uid = "t-c", rank = "a0"),
                    )
            val snap =
                SyncJson.SNAPSHOT
                    .encodeToString(
                        TaskSnapshot.serializer(),
                        TaskSnapshot.fromEntity(database.taskDao().getTaskById(pId)!!, "cat-shared", null, null, null),
                    )
            database.syncedRecordDao().upsertAll(
                listOf(
                    SyncedRecordEntity("t-p", "tasks", 1L, snap, 10L),
                    SyncedRecordEntity("t-c", "tasks", 1L, snap, 10L),
                ),
            )
            database.pendingChangeDao().deleteByKeys("categories", listOf("cat-shared", "cat-priv"))
            database.taskDao().updateTask(database.taskDao().getTaskById(pId)!!.copy(categoryId = privId))
            database.taskDao().updateTask(database.taskDao().getTaskById(cId)!!.copy(categoryId = privId))
            var reqCaptured: SyncPushRequestDto? = null
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns
                SyncApiResult.Success(pullResp("c1", emptyList(), listOf(owner("cat-shared"))))
            coEvery { apiClient.pushRaw(any(), any()) } answers {
                val req = SyncJson.PUSH_WIRE.decodeFromString(SyncPushRequestDto.serializer(), secondArg())
                reqCaptured = req
                val results =
                    listOf("t-p", "t-c").map { uid ->
                        val env = SyncRecordEnvelopeDto(uid, "TASK", 2L, deleted = true, deletedAt = 600L, updatedAt = 600L)
                        SyncPushItemResultDto(uid, "TASK", SyncPushOutcomeDto.TOMBSTONED, env)
                    }
                SyncApiResult.Success(SyncPushResponseDto(req.idempotencyKey, "2026-12-29T10:00:00Z", "c1", results))
            }

            assertThat(engine.syncNow(SyncTrigger.LOCAL_CHANGE)).isEqualTo(SyncRunResult.Success)
            assertThat(reqCaptured?.mutations?.map { it.uid to it.operation })
                .containsExactly("t-p" to SyncPushOperationDto.DELETE, "t-c" to SyncPushOperationDto.DELETE)
            assertThat(database.taskDao().getTaskByUid("t-p")).isNotNull()
            assertThat(database.taskDao().getTaskByUid("t-c")).isNotNull()
            assertThat(database.syncedRecordDao().getAll()).isEmpty()
            assertThat(database.tombstoneDao().get("t-p", "tasks")).isNull()
            assertThat(database.pendingChangeDao().getAll()).isEmpty()
        }

    @Test
    fun cursorExpired410_multiPageFullResync_prunesAbsentSyncedPreservesPrivateAndUnsynced() =
        runTest {
            val sharedId = database.categoryDao().insertCategory(CategoryEntity(name = "Shared", uid = "cat-shared", rank = "a0"))
            val lostId = database.categoryDao().insertCategory(CategoryEntity(name = "Lost", uid = "cat-lost", rank = "a1"))
            val privId = database.categoryDao().insertCategory(CategoryEntity(name = "Priv", uid = "cat-priv", rank = "a2"))
            val keep =
                database
                    .taskDao()
                    .insertTask(TaskEntity(title = "Keep", description = "", categoryId = sharedId, uid = "t-keep", rank = "a0"))
            val gone =
                database
                    .taskDao()
                    .insertTask(TaskEntity(title = "Gone", description = "", categoryId = sharedId, uid = "t-gone", rank = "a1"))
            database
                .taskDao()
                .insertTask(TaskEntity(title = "NewLocal", description = "", categoryId = sharedId, uid = "t-new", rank = "a2"))
            val lost =
                database
                    .taskDao()
                    .insertTask(TaskEntity(title = "LostT", description = "", categoryId = lostId, uid = "t-lost", rank = "a0"))
            database.taskDao().insertTask(TaskEntity(title = "PrivT", description = "", categoryId = privId, uid = "t-priv", rank = "a0"))
            database.syncedCategoryMembershipDao().replaceAll(
                listOf(
                    SyncedCategoryMembershipEntity("cat-shared", "OWNER", "2026-01-01T00:00:00Z"),
                    SyncedCategoryMembershipEntity("cat-lost", "OWNER", "2026-01-01T00:00:00Z"),
                ),
            )
            database.syncedRecordDao().upsertAll(
                listOf(
                    SyncedRecordEntity("t-keep", "tasks", 1L, snapOf(database.taskDao().getTaskById(keep)!!, "cat-shared"), 10L),
                    SyncedRecordEntity("t-gone", "tasks", 1L, snapOf(database.taskDao().getTaskById(gone)!!, "cat-shared"), 10L),
                    SyncedRecordEntity("t-lost", "tasks", 1L, snapOf(database.taskDao().getTaskById(lost)!!, "cat-lost"), 10L),
                ),
            )
            database
                .syncStateDao()
                .upsert(
                    com.mandrecode.tempo.core.data.entity
                        .SyncStateEntity(accountId = "acc-1", completedCursor = "expired"),
                )
            database.pendingChangeDao().deleteByKeys("categories", listOf("cat-shared", "cat-lost", "cat-priv"))
            database.pendingChangeDao().deleteByKeys("tasks", listOf("t-new", "t-lost", "t-priv"))
            var pullCalls = 0
            coEvery { apiClient.pull(any(), any(), any(), any()) } answers {
                pullCalls++
                when (pullCalls) {
                    1 -> {
                        SyncApiResult.Failure(SyncApiError.CursorExpired)
                    }

                    2 -> {
                        SyncApiResult
                            .Success(
                                pullResp(
                                    "p1",
                                    hasMore = true,
                                    changes = listOf(catEnv("cat-shared", "Shared", 10L, 20L)),
                                    memberships = emptyList(),
                                ),
                            )
                    }

                    else -> {
                        SyncApiResult
                            .Success(
                                pullResp(
                                    "p2",
                                    hasMore = false,
                                    changes = listOf(taskEnv("t-keep", "cat-shared", "Keep", 10L, 20L)),
                                    memberships = listOf(owner("cat-shared")),
                                ),
                            )
                    }
                }
            }

            assertThat(engine.syncNow(SyncTrigger.FOREGROUND)).isEqualTo(SyncRunResult.Success)
            assertThat(database.taskDao().getTaskByUid("t-gone")).isNull()
            assertThat(database.tombstoneDao().get("t-gone", "tasks")?.syncedAt).isEqualTo(nowMs)
            assertThat(database.taskDao().getAllTasksSync().map { it.uid }).containsExactly("t-keep", "t-new", "t-priv")
            assertThat(database.categoryDao().getCategoryByUid("cat-lost")).isNull()
            assertThat(database.tombstoneDao().get("t-lost", "tasks")).isNull()
            assertThat(database.tombstoneDao().get("cat-lost", "categories")).isNull()
            assertThat(database.syncedRecordDao().get("t-lost", "tasks")).isNull()
            assertThat(database.syncStateDao().get()?.completedCursor).isEqualTo("p2")
            assertThat(database.pendingChangeDao().get("t-gone", "tasks")).isNull()
            assertThat(database.pendingChangeDao().get("t-keep", "tasks")).isNull()
        }

    private fun owner(uid: String) = CategoryMembershipSummaryDto(uid, "OWNER", "2026-01-01T00:00:00Z")

    private fun snapOf(
        task: TaskEntity,
        catUid: String,
    ) = SyncJson.SNAPSHOT.encodeToString(TaskSnapshot.serializer(), TaskSnapshot.fromEntity(task, catUid, null, null, null))

    private fun pullResp(
        cursor: String,
        changes: List<SyncRecordEnvelopeDto>,
        memberships: List<CategoryMembershipSummaryDto>,
        hasMore: Boolean = false,
    ) = SyncPullResponseDto(cursor, hasMore, "2026-12-29T10:00:00Z", changes = changes, memberships = memberships)

    private fun catEnv(
        uid: String,
        name: String,
        createdAt: Long = 100L,
        updatedAt: Long = 200L,
    ) = SyncRecordEnvelopeDto(
        uid,
        "CATEGORY",
        1L,
        deleted = false,
        updatedAt = updatedAt,
        payload =
            SyncJson.SNAPSHOT
                .encodeToJsonElement(
                    CategoryRecordDto.serializer(),
                    CategoryRecordDto(name, sectionsEnabled = false, rank = "a0", createdAt = createdAt, updatedAt = updatedAt),
                ).jsonObject,
    )

    private fun secEnv(
        uid: String,
        catUid: String,
        name: String,
        createdAt: Long = 100L,
        updatedAt: Long = 200L,
    ) = SyncRecordEnvelopeDto(
        uid,
        "TASK_SECTION",
        1L,
        deleted = false,
        updatedAt = updatedAt,
        payload =
            SyncJson.SNAPSHOT
                .encodeToJsonElement(TaskSectionRecordDto.serializer(), TaskSectionRecordDto(catUid, name, "a0", createdAt, updatedAt))
                .jsonObject,
    )

    private fun taskEnv(
        uid: String,
        catUid: String,
        title: String,
        createdAt: Long = 100L,
        updatedAt: Long = 200L,
        version: Long = 1L,
    ) = SyncRecordEnvelopeDto(
        uid,
        "TASK",
        version,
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
                        categoryUid = catUid,
                        periodicityInterval = 1,
                        rank = "a0",
                        spawnEpoch = 0,
                        createdAt = createdAt,
                        updatedAt = updatedAt,
                    ),
                ).jsonObject,
    )
}
