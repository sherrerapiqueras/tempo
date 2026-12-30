package com.mandrecode.tempo.features.sync.data.engine

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.SyncStateEntity
import com.mandrecode.tempo.core.data.entity.SyncedCategoryMembershipEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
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
import com.mandrecode.tempo.features.sync.data.remote.SyncItemErrorDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPullResponseDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushItemResultDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushOutcomeDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushRequestDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushResponseDto
import com.mandrecode.tempo.features.sync.data.remote.SyncRecordEnvelopeDto
import com.mandrecode.tempo.features.sync.data.remote.TaskRecordDto
import com.mandrecode.tempo.features.sync.domain.model.SyncRunResult
import com.mandrecode.tempo.features.sync.domain.model.SyncTrigger
import com.mandrecode.tempo.features.sync.domain.repository.SyncScheduler
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant

class SyncEngineImplEdgeCasesTest {
    private val db = FakeSyncDatabase()
    private val apiClient = mockk<SyncApiClient>(relaxed = true)
    private val accountFlow = MutableStateFlow<CloudAccount?>(CloudAccount("acc-1", "dev-1"))
    private val accountRepo = mockk<CloudAccountRepository> { every { currentAccount } returns accountFlow }
    private val authExecutor =
        object : CloudAuthenticatedExecutor {
            var overrideFailure: CloudError? = null
            var lastResult: CloudResult<*>? = null

            override suspend fun <T> executeAuthenticated(block: AuthenticatedRequest<T>): CloudResult<T> {
                val res = overrideFailure?.let { CloudResult.Failure(it) } ?: block("tok-1")
                lastResult = res
                return res
            }
        }
    private val sideEffects = mockk<SyncSideEffectNotifier>(relaxed = true)
    private val scheduler = mockk<SyncScheduler>(relaxed = true)
    private val clock =
        object : Clock {
            override fun now(): Instant = Instant.fromEpochMilliseconds(50_000L)
        }

    private fun engine() =
        SyncEngineImpl(
            syncApiClient = apiClient,
            authExecutor = authExecutor,
            cloudAccountRepository = accountRepo,
            localApplier = SyncLocalApplier(db.entityDaos, db.metaDaos, db.txRunner),
            metaDaos = db.metaDaos,
            sideEffectNotifier = sideEffects,
            syncScheduler = scheduler,
            featureFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to true),
            baseUrl = "https://api.example.com",
            clock = clock,
        )

    private fun seedSharedTask(
        id: Long,
        uid: String,
    ) {
        if (1L !in db.categories) {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Shared", uid = "cat-1", rank = "a0")
            db.memberships["cat-1"] = SyncedCategoryMembershipEntity("cat-1", "OWNER", "2026-01-01T00:00:00Z")
        }
        db.tasks[id] = TaskEntity(id = id, title = uid, description = "", categoryId = 1L, uid = uid, rank = "a0")
        db.putPending(uid, "tasks", "upsert")
    }

    private fun emptyPull(
        cursor: String = "c1",
        changes: List<SyncRecordEnvelopeDto> = emptyList(),
    ) = SyncPullResponseDto(
        cursor = cursor,
        hasMore = false,
        serverTime = "2026-12-29T10:00:00Z",
        changes = changes,
        memberships = listOf(CategoryMembershipSummaryDto("cat-1", "OWNER", "2026-01-01T00:00:00Z")),
    )

    private fun taskEnv(uid: String) =
        SyncRecordEnvelopeDto(
            uid = uid,
            entityType = "TASK",
            version = 1L,
            deleted = false,
            updatedAt = 500L,
            payload =
                SyncJson.SNAPSHOT
                    .encodeToJsonElement(
                        TaskRecordDto.serializer(),
                        TaskRecordDto(
                            title = uid,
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
    fun givenOverHundredPendingTasks_whenSynced_thenSplitsIntoTwoPushBatches() =
        runTest {
            repeat(105) { idx -> seedSharedTask((idx + 1).toLong(), "t-$idx") }
            val batchSizes = mutableListOf<Int>()
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns SyncApiResult.Success(emptyPull())
            coEvery { apiClient.pushRaw(any(), any()) } answers {
                val req = SyncJson.PUSH_WIRE.decodeFromString(SyncPushRequestDto.serializer(), secondArg())
                batchSizes += req.mutations.size
                val results =
                    req.mutations.map { m ->
                        SyncPushItemResultDto(m.uid, "TASK", SyncPushOutcomeDto.APPLIED, taskEnv(m.uid))
                    }
                SyncApiResult.Success(SyncPushResponseDto(req.idempotencyKey, "2026-12-29T10:00:00Z", "c1", results))
            }

            assertThat(engine().syncNow(SyncTrigger.MANUAL)).isEqualTo(SyncRunResult.Success)
            assertThat(batchSizes).containsExactly(100, 5).inOrder()
            assertThat(db.pendingChanges).isEmpty()
        }

    @Test
    fun givenPushCursorExpiredMidPhase_whenSynced_thenRunsFullResyncAndCompletes() =
        runTest {
            seedSharedTask(1L, "t-1")
            db.syncStateFlow.value = SyncStateEntity(accountId = "acc-1", completedCursor = "c0")
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns SyncApiResult.Success(emptyPull("c-fresh"))
            coEvery { apiClient.pushRaw(any(), any()) } returns SyncApiResult.Failure(SyncApiError.CursorExpired)

            assertThat(engine().syncNow(SyncTrigger.PERIODIC)).isEqualTo(SyncRunResult.Success)
            assertThat(db.syncStateFlow.value?.completedCursor).isEqualTo("c-fresh")
            assertThat(db.inFlightBatch).isNull()
        }

    @Test
    fun givenRetryableItemRejection_whenPushed_thenReturnsRetryableAndKeepsPending() =
        runTest {
            seedSharedTask(1L, "t-retry")
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns SyncApiResult.Success(emptyPull())
            coEvery { apiClient.pushRaw(any(), any()) } answers {
                val req = SyncJson.PUSH_WIRE.decodeFromString(SyncPushRequestDto.serializer(), secondArg())
                val item =
                    SyncPushItemResultDto(
                        uid = "t-retry",
                        entityType = "TASK",
                        status = SyncPushOutcomeDto.REJECTED,
                        error = SyncItemErrorDto("SERVICE_UNAVAILABLE", "temp", retryable = true),
                    )
                SyncApiResult.Success(
                    SyncPushResponseDto(req.idempotencyKey, "2026-12-29T10:00:00Z", "c1", listOf(item)),
                )
            }

            val result = engine().syncNow(SyncTrigger.LOCAL_CHANGE)

            assertThat(result).isInstanceOf(SyncRunResult.RetryableFailure::class.java)
            assertThat(db.pendingChanges).containsKey("t-retry" to "tasks")
        }

    @Test
    fun givenSideEffectNotifierThrows_whenPullCommits_thenSwallowsErrorAndSucceeds() =
        runTest {
            db.categories[1L] = CategoryEntity(id = 1L, name = "Shared", uid = "cat-1", rank = "a0")
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns
                SyncApiResult.Success(emptyPull("c1", listOf(taskEnv("t-1"))))
            coEvery { sideEffects.onLocalDataChanged(any()) } throws IllegalStateException("alarm failed")

            assertThat(engine().syncNow(SyncTrigger.PERIODIC)).isEqualTo(SyncRunResult.Success)
            assertThat(db.tasks).hasSize(1)
        }

    @Test
    fun givenUnauthorizedAndCloudAuthErrors_whenSynced_thenMapsToSessionRevoked() =
        runTest {
            coEvery { apiClient.pull(any(), any(), any(), any()) } returns
                SyncApiResult.Failure(SyncApiError.Unauthorized)
            val unauth = engine().syncNow(SyncTrigger.PERIODIC)
            assertThat(unauth).isInstanceOf(SyncRunResult.PermanentFailure::class.java)
            assertThat(authExecutor.lastResult).isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))

            authExecutor.overrideFailure = CloudError.NotSignedIn
            assertThat(engine().syncNow(SyncTrigger.PERIODIC)).isInstanceOf(SyncRunResult.PermanentFailure::class.java)

            authExecutor.overrideFailure = CloudError.Disabled
            assertThat(engine().syncNow(SyncTrigger.PERIODIC)).isInstanceOf(SyncRunResult.PermanentFailure::class.java)
            verify(atLeast = 3) { scheduler.cancelAll() }
        }

    @Test
    fun givenSyncCancelledMidFlight_whenIdlePreviously_thenResetsStuckSyncingToIdle() =
        runTest {
            coEvery { apiClient.pull(any(), any(), any(), any()) } throws CancellationException("cancelled")

            val thrown = runCatching { engine().syncNow(SyncTrigger.MANUAL) }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(CancellationException::class.java)
            assertThat(db.syncStateFlow.value?.status).isEqualTo(SyncStateEntity.STATUS_IDLE)
        }

    @Test
    fun givenSyncCancelledMidFlight_whenPreviousErrorExists_thenRestoresFailedStatus() =
        runTest {
            db.syncStateFlow.value =
                SyncStateEntity(
                    accountId = "acc-1",
                    status = SyncStateEntity.STATUS_FAILED,
                    lastErrorKind = "NETWORK",
                    lastSuccessfulSyncAt = 1_234L,
                    consecutiveFailures = 2,
                )
            coEvery { apiClient.pull(any(), any(), any(), any()) } throws CancellationException("cancelled")

            val thrown = runCatching { engine().syncNow(SyncTrigger.MANUAL) }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(CancellationException::class.java)
            val state = db.syncStateFlow.value
            assertThat(state?.status).isEqualTo(SyncStateEntity.STATUS_FAILED)
            assertThat(state?.lastSuccessfulSyncAt).isEqualTo(1_234L)
            assertThat(state?.consecutiveFailures).isEqualTo(2)
        }
}
