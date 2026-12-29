package com.mandrecode.tempo.features.sync.data.engine

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.SyncStateEntity
import com.mandrecode.tempo.core.data.entity.SyncedCategoryMembershipEntity
import com.mandrecode.tempo.core.data.entity.SyncedRecordEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TombstoneEntity
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.AuthenticatedRequest
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAuthenticatedExecutor
import com.mandrecode.tempo.features.sync.data.diff.SyncJson
import com.mandrecode.tempo.features.sync.data.remote.CategoryMembershipSummaryDto
import com.mandrecode.tempo.features.sync.data.remote.SyncApiClient
import com.mandrecode.tempo.features.sync.data.remote.SyncApiError
import com.mandrecode.tempo.features.sync.data.remote.SyncApiResult
import com.mandrecode.tempo.features.sync.data.remote.SyncPullResponseDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushItemResultDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushOutcomeDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushRequestDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushResponseDto
import com.mandrecode.tempo.features.sync.data.remote.SyncRecordEnvelopeDto
import com.mandrecode.tempo.features.sync.data.remote.TaskRecordDto
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureKind
import com.mandrecode.tempo.features.sync.domain.model.SyncRunResult
import com.mandrecode.tempo.features.sync.domain.model.SyncTrigger
import com.mandrecode.tempo.features.sync.domain.repository.SyncScheduler
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant

class SyncEngineImplTest {
    private val db = FakeSyncDatabase()
    private val apiClient = mockk<SyncApiClient>(relaxed = true)
    private val accountFlow =
        MutableStateFlow<CloudAccount?>(
            CloudAccount("acc-1", "dev-1"),
        )
    private val accountRepo = mockk<CloudAccountRepository> { every { currentAccount } returns accountFlow }
    private val authExecutor =
        object : CloudAuthenticatedExecutor {
            var overrideFailure: CloudError? = null

            override suspend fun <T> executeAuthenticated(block: AuthenticatedRequest<T>): CloudResult<T> =
                overrideFailure?.let { CloudResult.Failure(it) } ?: block("tok-1")
        }
    private val sideEffects = mockk<SyncSideEffectNotifier>(relaxed = true)
    private val scheduler = mockk<SyncScheduler>(relaxed = true)
    private var nowMs = 10_000L
    private val clock =
        object : Clock {
            override fun now(): Instant = Instant.fromEpochMilliseconds(nowMs)
        }

    private fun engine(
        flagEnabled: Boolean = true,
        baseUrl: String = "https://api.example.com",
    ) = SyncEngineImpl(
        syncApiClient = apiClient,
        authExecutor = authExecutor,
        cloudAccountRepository = accountRepo,
        localApplier = SyncLocalApplier(db.entityDaos, db.metaDaos, db.txRunner),
        metaDaos = db.metaDaos,
        sideEffectNotifier = sideEffects,
        syncScheduler = scheduler,
        featureFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to flagEnabled),
        baseUrl = baseUrl,
        clock = clock,
    )

    private fun emptyPull(
        cursor: String = "c1",
        hasMore: Boolean = false,
        memberships: List<CategoryMembershipSummaryDto> =
            listOf(CategoryMembershipSummaryDto("cat-1", "OWNER", "2026-01-01T00:00:00Z")),
    ) = SyncPullResponseDto(
        cursor = cursor,
        hasMore = hasMore,
        serverTime = "2026-12-29T10:00:00Z",
        changes = emptyList(),
        memberships = memberships,
    )

    private fun taskEnvelope(
        uid: String,
        title: String,
        version: Long = 1L,
    ) = SyncRecordEnvelopeDto(
        uid = uid,
        entityType = "TASK",
        version = version,
        deleted = false,
        updatedAt = 500L,
        payload =
            SyncJson.SNAPSHOT
                .encodeToJsonElement(
                    TaskRecordDto.serializer(),
                    TaskRecordDto(
                        title = title,
                        description = "",
                        isCompleted = false,
                        categoryUid = "cat-1",
                        periodicityInterval = 1,
                        rank = "a0",
                        spawnEpoch = 0,
                        createdAt = 10L,
                        updatedAt = 500L,
                    ),
                ).jsonObject,
    )

    @Test
    fun givenNoAccountOrDisabled_whenSyncNowCalled_thenPerformsZeroNetworkAndCancelsWork() =
        runTest {
            accountFlow.value = null
            assertThat(engine().syncNow(SyncTrigger.PERIODIC)).isEqualTo(SyncRunResult.Skipped)
            assertThat(engine(flagEnabled = false).syncNow(SyncTrigger.PERIODIC)).isEqualTo(SyncRunResult.Skipped)
            assertThat(engine(baseUrl = "").syncNow(SyncTrigger.PERIODIC)).isEqualTo(SyncRunResult.Skipped)

            coVerify(exactly = 0) { apiClient.pull(any(), any(), any(), any()) }
            coVerify(exactly = 0) { apiClient.pushRaw(any(), any()) }
            verify(exactly = 3) { scheduler.cancelAll() }
        }

    @Test
    fun givenInterruptedPush_whenNewEngineInstanceRetries_thenReplaysExactIdempotencyKeyAndBody() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Shared", uid = "cat-1", rank = "a0")
            db.tasks[1L] =
                TaskEntity(
                    id = 1L,
                    title = "Offline edit",
                    description = "",
                    categoryId = 1L,
                    uid = "t-1",
                    rank = "a0",
                    createdAt = 10L,
                    updatedAt = 20L,
                )
            db.memberships["cat-1"] = SyncedCategoryMembershipEntity("cat-1", "OWNER", "2026-01-01T00:00:00Z")
            db.syncStateFlow.value = SyncStateEntity(accountId = "acc-1", completedCursor = "c0")
            db.putPending("t-1", "tasks", "upsert")

            val pushedBodies = mutableListOf<String>()
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns SyncApiResult.Success(emptyPull("c1"))
            coEvery { apiClient.pushRaw(any(), any()) } answers {
                val raw = secondArg<String>()
                pushedBodies += raw
                if (pushedBodies.size == 1) {
                    SyncApiResult.Failure(SyncApiError.NetworkError)
                } else {
                    val req = SyncJson.PUSH_WIRE.decodeFromString(SyncPushRequestDto.serializer(), raw)
                    SyncApiResult.Success(
                        SyncPushResponseDto(
                            idempotencyKey = req.idempotencyKey,
                            serverTime = "2026-12-29T10:00:00Z",
                            cursor = "c1",
                            results =
                                listOf(
                                    SyncPushItemResultDto(
                                        "t-1",
                                        "TASK",
                                        SyncPushOutcomeDto.APPLIED,
                                        taskEnvelope("t-1", "Offline edit", 1L),
                                    ),
                                ),
                        ),
                    )
                }
            }

            val firstRun = engine().syncNow(SyncTrigger.LOCAL_CHANGE)
            assertThat(firstRun).isInstanceOf(SyncRunResult.RetryableFailure::class.java)
            assertThat(db.inFlightBatch).isNotNull()

            // Fresh instance simulates process restart: MUST replay the persisted batch identically.
            val secondRun = engine().syncNow(SyncTrigger.PERIODIC)
            assertThat(secondRun).isEqualTo(SyncRunResult.Success)
            assertThat(pushedBodies).hasSize(2)
            assertThat(pushedBodies[1]).isEqualTo(pushedBodies[0])
            assertThat(db.inFlightBatch).isNull()
            assertThat(db.pendingChanges).isEmpty()
            assertThat(db.syncedRecords["t-1" to "tasks"]?.serverVersion).isEqualTo(1L)
        }

    @Test
    fun givenExpiredCursorOnIncrementalPull_whenSynced_thenPagesFullResyncWithFalseOnContinuation() =
        runTest {
            db.syncStateFlow.value = SyncStateEntity(accountId = "acc-1", completedCursor = "expired-c")
            val calls = mutableListOf<Pair<String?, Boolean>>()
            coEvery { apiClient.pull(any(), any(), any(), any()) } answers {
                val cursor = secondArg<String?>()
                val fullResync = arg<Boolean>(3)
                calls += cursor to fullResync
                when (calls.size) {
                    1 -> SyncApiResult.Failure(SyncApiError.CursorExpired)
                    2 -> SyncApiResult.Success(emptyPull(cursor = "resync-p1", hasMore = true))
                    else -> SyncApiResult.Success(emptyPull(cursor = "resync-done", hasMore = false))
                }
            }

            val result = engine().syncNow(SyncTrigger.FOREGROUND)

            assertThat(result).isEqualTo(SyncRunResult.Success)
            assertThat(calls)
                .containsExactly(
                    "expired-c" to false,
                    null to true,
                    "resync-p1" to false,
                ).inOrder()
            assertThat(db.syncStateFlow.value!!.completedCursor).isEqualTo("resync-done")
            assertThat(db.syncStateFlow.value!!.pendingPullIsFullResync).isFalse()
        }

    @Test
    fun givenRepeatedFullResyncCursorExpiry_whenSynced_thenStopsAfterTwoRestarts() =
        runTest {
            db.syncStateFlow.value = SyncStateEntity(accountId = "acc-1", pendingPullIsFullResync = true)
            var pullCount = 0
            coEvery { apiClient.pull(any(), any(), any(), any()) } answers {
                pullCount++
                SyncApiResult.Failure(SyncApiError.CursorExpired)
            }

            val result = engine().syncNow(SyncTrigger.PERIODIC)

            assertThat(result).isInstanceOf(SyncRunResult.RetryableFailure::class.java)
            assertThat(pullCount).isEqualTo(SyncEngineImpl.MAX_FULL_RESYNC_RESTARTS + 1)
        }

    @Test
    fun givenDifferentAccountId_whenSynced_thenResetsSyncMetadataAndTombstoneSyncedAtButKeepsLocalRows() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Keep", uid = "cat-1", rank = "a0")
            db.syncStateFlow.value = SyncStateEntity(accountId = "old-acc", completedCursor = "old-cursor")
            db.syncedRecords["t-1" to "tasks"] = SyncedRecordEntity("t-1", "tasks", 1L, "{}", 1L)
            db.tombstones["t-gone" to "tasks"] = TombstoneEntity("t-gone", "tasks", deletedAt = 100L, syncedAt = 200L)
            coEvery { apiClient.pull(any(), isNull(), any(), eq(true)) } returns
                SyncApiResult.Success(emptyPull("fresh-c"))

            val result = engine().syncNow(SyncTrigger.MANUAL)

            assertThat(result).isEqualTo(SyncRunResult.Success)
            assertThat(db.categories[1L]?.name).isEqualTo("Keep")
            assertThat(db.syncedRecords).isEmpty()
            assertThat(db.tombstones["t-gone" to "tasks"]?.syncedAt).isNull()
            assertThat(db.syncStateFlow.value!!.accountId).isEqualTo("acc-1")
            assertThat(db.syncStateFlow.value!!.completedCursor).isEqualTo("fresh-c")
        }

    @Test
    fun givenRateLimitAndAuthRevocation_whenSynced_thenClassifiesRetryableVsPermanent() =
        runTest {
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns
                SyncApiResult.Failure(SyncApiError.RateLimited(retryAfterSeconds = 60L))

            val rateLimited = engine().syncNow(SyncTrigger.PERIODIC)
            assertThat(rateLimited).isInstanceOf(SyncRunResult.RetryableFailure::class.java)
            assertThat((rateLimited as SyncRunResult.RetryableFailure).failure.kind)
                .isEqualTo(SyncFailureKind.RATE_LIMITED)
            assertThat(db.syncStateFlow.value!!.nextRetryAfterMillis).isEqualTo(nowMs + 60_000L)

            authExecutor.overrideFailure = CloudError.SessionRevoked
            val revoked = engine().syncNow(SyncTrigger.PERIODIC)
            assertThat(revoked).isInstanceOf(SyncRunResult.PermanentFailure::class.java)
            assertThat(db.syncStateFlow.value).isNull()
            verify(exactly = 1) { scheduler.cancelAll() }
        }

    @Test
    fun givenConflictOnInFlightPush_whenRetried_thenDropsInFlightBatchAndCompletesCycle() =
        runTest {
            db.inFlightBatch =
                com.mandrecode.tempo.core.data.entity.SyncInFlightBatchEntity(
                    idempotencyKey = "k-conflict",
                    requestBodyJson = "{}",
                    cursorUsed = "c0",
                    entriesJson = "[]",
                    createdAt = 1L,
                )
            coEvery { apiClient.pushRaw(any(), any()) } returns SyncApiResult.Failure(SyncApiError.Conflict)
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns SyncApiResult.Success(emptyPull("c1"))

            val result = engine().syncNow(SyncTrigger.PERIODIC)

            assertThat(result).isEqualTo(SyncRunResult.Success)
            assertThat(db.inFlightBatch).isNull()
        }

    @Test
    fun givenCursorExpiredAndInvalidRequestOnInFlightPush_whenSynced_thenRecoversOrFailsPermanently() =
        runTest {
            db.inFlightBatch =
                com.mandrecode.tempo.core.data.entity.SyncInFlightBatchEntity(
                    idempotencyKey = "k-1",
                    requestBodyJson = "{}",
                    cursorUsed = "old",
                    entriesJson = "[]",
                    createdAt = 1L,
                )
            coEvery { apiClient.pushRaw(any(), any()) } returns SyncApiResult.Failure(SyncApiError.CursorExpired)
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns SyncApiResult.Success(emptyPull("c-new"))
            assertThat(engine().syncNow(SyncTrigger.PERIODIC)).isEqualTo(SyncRunResult.Success)
            assertThat(db.inFlightBatch).isNull()

            db.inFlightBatch =
                com.mandrecode.tempo.core.data.entity.SyncInFlightBatchEntity(
                    idempotencyKey = "k-2",
                    requestBodyJson = "{}",
                    cursorUsed = "c-new",
                    entriesJson = "[]",
                    createdAt = 2L,
                )
            coEvery { apiClient.pushRaw(any(), any()) } returns
                SyncApiResult.Failure(SyncApiError.InvalidRequest("INVALID_REQUEST"))
            val invalid = engine().syncNow(SyncTrigger.PERIODIC)
            assertThat(invalid).isInstanceOf(SyncRunResult.PermanentFailure::class.java)
            assertThat(db.inFlightBatch).isNull()
        }

    @Test
    fun givenNonRetryableServerErrorAndForbiddenAndClear_whenHandled_thenMapsCorrectly() =
        runTest {
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns
                SyncApiResult.Failure(SyncApiError.ServerError(500, "INTERNAL_ERROR", retryable = false))
            assertThat(engine().syncNow(SyncTrigger.PERIODIC)).isInstanceOf(SyncRunResult.PermanentFailure::class.java)

            coEvery { apiClient.pull(any(), any(), any(), any()) } returns
                SyncApiResult.Failure(SyncApiError.Forbidden)
            assertThat(engine().syncNow(SyncTrigger.PERIODIC)).isInstanceOf(SyncRunResult.PermanentFailure::class.java)

            engine().clearSyncState()
            assertThat(db.syncStateFlow.value).isNull()
        }

    @Test
    fun givenMultiPageIncrementalPullAndCloudErrors_whenSynced_thenPagesAndMapsAllErrors() =
        runTest {
            var pullCalls = 0
            coEvery { apiClient.pull(any(), any(), any(), any()) } answers {
                pullCalls++
                if (pullCalls == 1) {
                    SyncApiResult.Success(emptyPull(cursor = "p1", hasMore = true))
                } else {
                    SyncApiResult.Success(emptyPull(cursor = "p2", hasMore = false))
                }
            }
            assertThat(engine().syncNow(SyncTrigger.PERIODIC)).isEqualTo(SyncRunResult.Success)
            assertThat(pullCalls).isEqualTo(2)
            assertThat(db.syncStateFlow.value?.completedCursor).isEqualTo("p2")

            authExecutor.overrideFailure = CloudError.RateLimited(retryAfterSeconds = 12L)
            assertThat(engine().syncNow(SyncTrigger.PERIODIC)).isInstanceOf(SyncRunResult.RetryableFailure::class.java)

            authExecutor.overrideFailure = CloudError.NetworkError
            assertThat(engine().syncNow(SyncTrigger.PERIODIC)).isInstanceOf(SyncRunResult.RetryableFailure::class.java)

            authExecutor.overrideFailure = CloudError.ServerError(503, "SERVICE_UNAVAILABLE")
            assertThat(engine().syncNow(SyncTrigger.PERIODIC)).isInstanceOf(SyncRunResult.RetryableFailure::class.java)
        }

    @Test
    fun givenPullHitsMaxPagesLimit_whenSynced_thenEnqueuesContinuationSkipsPushAndKeepsLastSuccess() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Shared", uid = "cat-1", rank = "a0")
            db.tasks[1L] =
                TaskEntity(id = 1L, title = "Pending", description = "", categoryId = 1L, uid = "t-1", rank = "a0")
            db.memberships["cat-1"] = SyncedCategoryMembershipEntity("cat-1", "OWNER", "2026-01-01T00:00:00Z")
            db.syncStateFlow.value =
                SyncStateEntity(accountId = "acc-1", completedCursor = "c0", lastSuccessfulSyncAt = 1_000L)
            db.putPending("t-1", "tasks", "upsert")
            var pageNum = 0
            coEvery { apiClient.pull(any(), any(), any(), any()) } answers {
                pageNum++
                SyncApiResult.Success(emptyPull(cursor = "p-$pageNum", hasMore = true))
            }

            val result = engine().syncNow(SyncTrigger.PERIODIC)

            assertThat(result).isEqualTo(SyncRunResult.Success)
            assertThat(pageNum).isEqualTo(SyncEngineImpl.MAX_PULL_PAGES_PER_RUN)
            coVerify(exactly = 0) { apiClient.pushRaw(any(), any()) }
            verify(exactly = 1) { scheduler.requestImmediateSync() }
            assertThat(db.syncStateFlow.value?.pendingPullCursor).isEqualTo("p-50")
            assertThat(db.syncStateFlow.value?.lastSuccessfulSyncAt).isEqualTo(1_000L)
            assertThat(db.syncStateFlow.value?.status).isEqualTo(SyncStateEntity.STATUS_IDLE)
        }
}
