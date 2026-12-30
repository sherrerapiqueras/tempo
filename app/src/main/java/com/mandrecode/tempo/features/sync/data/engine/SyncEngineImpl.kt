package com.mandrecode.tempo.features.sync.data.engine

import com.mandrecode.tempo.core.data.entity.SyncInFlightBatchEntity
import com.mandrecode.tempo.core.data.entity.SyncStateEntity
import com.mandrecode.tempo.core.di.CloudApiBaseUrl
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudLogLevel
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import com.mandrecode.tempo.features.cloud.domain.repository.CloudActivityLogStore
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAuthenticatedExecutor
import com.mandrecode.tempo.features.sync.data.diff.SparsePatchBuilder
import com.mandrecode.tempo.features.sync.data.diff.SyncJson
import com.mandrecode.tempo.features.sync.data.remote.SyncApiClient
import com.mandrecode.tempo.features.sync.data.remote.SyncApiError
import com.mandrecode.tempo.features.sync.data.remote.SyncApiResult
import com.mandrecode.tempo.features.sync.data.remote.SyncPushRequestDto
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureInfo
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureKind
import com.mandrecode.tempo.features.sync.domain.model.SyncRunResult
import com.mandrecode.tempo.features.sync.domain.model.SyncTrigger
import com.mandrecode.tempo.features.sync.domain.repository.SyncEngine
import com.mandrecode.tempo.features.sync.domain.repository.SyncScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock

/**
 * Orchestrates milestone 2.0 delta sync cycles (#294):
 * `retry in-flight batch -> pull -> push (bounded batches) -> follow-up pull`.
 *
 * Strictly serialized by [syncMutex], zero network activity when disabled or signed out, and
 * privacy-safe diagnostics (no task titles, cursors, tokens, idempotency keys, or account IDs).
 */
@Singleton
class SyncEngineImpl
    @Inject
    constructor(
        private val syncApiClient: SyncApiClient,
        private val authExecutor: CloudAuthenticatedExecutor,
        private val cloudAccountRepository: CloudAccountRepository,
        private val localApplier: SyncLocalApplier,
        private val metaDaos: SyncMetaDaos,
        private val sideEffectNotifier: SyncSideEffectNotifier,
        private val syncScheduler: SyncScheduler,
        private val featureFlags: FeatureFlags,
        @CloudApiBaseUrl private val baseUrl: String,
        private val clock: Clock,
    ) : SyncEngine {
        private val syncMutex = Mutex()
        private val pushPlanner = SyncPushPlanner()
        private val stateStore = SyncEngineStateStore(metaDaos, localApplier, syncScheduler)

        @Inject
        internal lateinit var activityLogStore: CloudActivityLogStore

        override suspend fun syncNow(trigger: SyncTrigger): SyncRunResult =
            syncMutex.withLock {
                val account = activeAccountOrNull(featureFlags, baseUrl, cloudAccountRepository)
                if (account == null) {
                    syncScheduler.cancelAll()
                    SyncRunResult.Skipped
                } else {
                    val logger = if (::activityLogStore.isInitialized) activityLogStore else null
                    logger?.recordAppLog(CloudLogLevel.INFO, "SyncEngine", "Sync started trigger=${trigger.name}")
                    try {
                        executeCycle(account.accountId).also { result ->
                            logger?.recordSyncResult(result)
                        }
                    } catch (e: CancellationException) {
                        logger?.recordAppLog(CloudLogLevel.WARN, "SyncEngine", "Sync cancelled")
                        withContext(NonCancellable) {
                            stateStore.resetStuckSyncing(account.accountId)
                        }
                        throw e
                    }
                }
            }

        override suspend fun clearSyncState() {
            syncMutex.withLock {
                localApplier.clearSyncState()
            }
        }

        private suspend fun executeCycle(accountId: String): SyncRunResult {
            val nowMs = clock.now().toEpochMilliseconds()
            stateStore.prepareAccountState(accountId, nowMs)
            val runStats = CycleStats()

            val inFlightFailure = retryInFlightIfPresent(accountId, nowMs, runStats)
            val pullOutcome = if (inFlightFailure == null) runPullPhase(accountId, nowMs) else null
            val canPush = inFlightFailure == null && pullOutcome == PullOutcome.Completed
            val pushFailure = if (canPush) runPushPhase(accountId, nowMs, runStats) else null
            val needsFollowUp = canPush && pushFailure == null && runStats.needsFollowUpPull
            val followUpOutcome = if (needsFollowUp) runIncrementalPull(accountId, nowMs) else PullOutcome.Completed
            return when {
                inFlightFailure != null -> {
                    inFlightFailure
                }

                pullOutcome != null && pullOutcome != PullOutcome.Completed -> {
                    finishPullOutcome(stateStore, accountId, pullOutcome)
                }

                pushFailure != null -> {
                    pushFailure
                }

                followUpOutcome != PullOutcome.Completed -> {
                    finishPullOutcome(stateStore, accountId, followUpOutcome)
                }

                else -> {
                    stateStore.finalizeSuccess(accountId, nowMs, runStats.permanentErrorCode)
                    SyncRunResult.Success
                }
            }
        }

        private suspend fun retryInFlightIfPresent(
            accountId: String,
            nowMs: Long,
            runStats: CycleStats,
        ): SyncRunResult? {
            val inFlight = metaDaos.inFlightBatchDao.get() ?: return null
            val entries =
                SyncJson.SNAPSHOT.decodeFromString(
                    ListSerializer(PushedJournalEntry.serializer()),
                    inFlight.entriesJson,
                )
            val call =
                callAuthenticated(authExecutor) { token ->
                    syncApiClient.pushRaw(token, inFlight.requestBodyJson)
                }
            return when (call) {
                is AuthCallResult.Success -> {
                    val summary = localApplier.applyPushResponse(call.data, entries, nowMs)
                    notifySideEffects(summary.effects)
                    runStats.recordPushSummary(summary)
                    null
                }

                is AuthCallResult.CursorExpired -> {
                    metaDaos.inFlightBatchDao.deleteAll()
                    stateStore.beginFullResync(accountId)
                    null
                }

                is AuthCallResult.Conflict -> {
                    metaDaos.inFlightBatchDao.deleteAll()
                    null
                }

                is AuthCallResult.SessionRevoked -> {
                    stateStore.handleSessionRevoked()
                }

                is AuthCallResult.InvalidRequest -> {
                    metaDaos.inFlightBatchDao.deleteAll()
                    stateStore.failPermanent(
                        accountId,
                        SyncFailureInfo(SyncFailureKind.PERMANENT_REJECTION, call.code),
                    )
                }

                is AuthCallResult.Failure -> {
                    stateStore.handleSyncApiError(accountId, nowMs, call.error)
                }
            }
        }

        private suspend fun runPullPhase(
            accountId: String,
            nowMs: Long,
        ): PullOutcome {
            val state = metaDaos.syncStateDao.get() ?: SyncStateEntity(accountId = accountId)
            return if (state.pendingPullIsFullResync) {
                runFullResync(accountId, nowMs)?.let(PullOutcome::Failed) ?: PullOutcome.Completed
            } else {
                runIncrementalPull(accountId, nowMs)
            }
        }

        private suspend fun runIncrementalPull(
            accountId: String,
            nowMs: Long,
        ): PullOutcome {
            val state = metaDaos.syncStateDao.get() ?: SyncStateEntity(accountId = accountId)
            var cursor = state.pendingPullCursor ?: state.completedCursor
            var fullResync = cursor == null
            var pages = 0
            var failure: SyncRunResult? = null
            var done = false

            while (!done && pages < MAX_PULL_PAGES_PER_RUN) {
                val call =
                    callAuthenticated(authExecutor) { token ->
                        syncApiClient.pull(token, cursor, SyncApiClient.DEFAULT_PULL_LIMIT, fullResync)
                    }
                when (call) {
                    is AuthCallResult.Success -> {
                        val effects = localApplier.applyPullPage(accountId, call.data, nowMs)
                        notifySideEffects(effects)
                        pages++
                        if (call.data.hasMore) {
                            cursor = call.data.cursor
                            fullResync = false
                        } else {
                            done = true
                        }
                    }

                    is AuthCallResult.CursorExpired -> {
                        stateStore.beginFullResync(accountId)
                        failure = runFullResync(accountId, nowMs)
                        done = true
                    }

                    else -> {
                        failure = stateStore.mapNonSuccessCall(accountId, nowMs, call)
                        done = true
                    }
                }
            }
            return when {
                !done -> {
                    syncScheduler.requestImmediateSync()
                    PullOutcome.MorePagesRemaining
                }

                failure != null -> {
                    PullOutcome.Failed(failure)
                }

                else -> {
                    PullOutcome.Completed
                }
            }
        }

        private suspend fun runFullResync(
            accountId: String,
            nowMs: Long,
        ): SyncRunResult? {
            var restarts = 0
            var finished = false
            var outcome: SyncRunResult? = null
            while (!finished && restarts <= MAX_FULL_RESYNC_RESTARTS) {
                when (val attempt = runFullResyncAttempt(accountId, nowMs)) {
                    ResyncAttempt.Completed -> {
                        finished = true
                    }

                    ResyncAttempt.RestartRequired -> {
                        restarts++
                    }

                    is ResyncAttempt.Failed -> {
                        outcome = attempt.result
                        finished = true
                    }
                }
            }
            return if (finished) {
                outcome
            } else {
                stateStore.failRetryable(
                    accountId,
                    nowMs,
                    SyncFailureInfo(SyncFailureKind.SERVER, CODE_SYNC_CURSOR_EXPIRED),
                )
            }
        }

        private suspend fun runFullResyncAttempt(
            accountId: String,
            nowMs: Long,
        ): ResyncAttempt {
            val state = metaDaos.syncStateDao.get() ?: SyncStateEntity(accountId = accountId)
            var cursor = state.pendingPullCursor
            var requestFullResync = cursor == null
            var result: ResyncAttempt? = null

            while (result == null) {
                val call =
                    callAuthenticated(authExecutor) { token ->
                        syncApiClient.pull(token, cursor, SyncApiClient.DEFAULT_PULL_LIMIT, requestFullResync)
                    }
                when (call) {
                    is AuthCallResult.Success -> {
                        localApplier.stageFullResyncPage(accountId, call.data)
                        if (call.data.hasMore) {
                            cursor = call.data.cursor
                            requestFullResync = false
                        } else {
                            val effects =
                                localApplier.commitFullResync(accountId, call.data.cursor, call.data.memberships, nowMs)
                            notifySideEffects(effects)
                            result = ResyncAttempt.Completed
                        }
                    }

                    is AuthCallResult.CursorExpired -> {
                        stateStore.beginFullResync(accountId)
                        result = ResyncAttempt.RestartRequired
                    }

                    else -> {
                        result = ResyncAttempt.Failed(stateStore.mapNonSuccessCall(accountId, nowMs, call))
                    }
                }
            }
            return result
        }

        private suspend fun runPushPhase(
            accountId: String,
            nowMs: Long,
            runStats: CycleStats,
        ): SyncRunResult? {
            var batchesRun = 0
            var outcome: SyncRunResult? = null
            var done = false

            while (!done && batchesRun < MAX_PUSH_BATCHES_PER_RUN) {
                val plan = pushPlanner.plan(localApplier.loadPushPlanningState())
                localApplier.acknowledgeSkipped(plan.skippedEntries)
                if (plan.mutations.isEmpty()) {
                    done = true
                } else {
                    persistFirstBatch(plan.mutations, nowMs)
                    batchesRun++
                    val step = retryInFlightIfPresent(accountId, nowMs, runStats)
                    when {
                        step != null -> {
                            outcome = step
                            done = true
                        }

                        metaDaos.syncStateDao.get()?.pendingPullIsFullResync == true -> {
                            outcome = runFullResync(accountId, nowMs)
                            done = true
                        }

                        runStats.hasRetryableItemFailure -> {
                            outcome =
                                stateStore.failRetryable(
                                    accountId,
                                    nowMs,
                                    SyncFailureInfo(SyncFailureKind.SERVER),
                                )
                            done = true
                        }
                    }
                }
            }
            if (!done) syncScheduler.requestImmediateSync()
            return outcome
        }

        private suspend fun persistFirstBatch(
            mutations: List<PlannedMutation>,
            nowMs: Long,
        ) {
            val completedCursor = metaDaos.syncStateDao.get()?.completedCursor
            val idempotencyKey = UUID.randomUUID().toString()
            val firstBatch =
                SparsePatchBuilder
                    .chunkMutations(mutations, completedCursor, idempotencyKey) { it.mutation }
                    .first()
            val rawBody =
                SparsePatchBuilder.serializePushRequest(
                    SyncPushRequestDto(
                        idempotencyKey = idempotencyKey,
                        cursor = completedCursor,
                        mutations = firstBatch.map { it.mutation },
                    ),
                )
            val entriesJson =
                SyncJson.SNAPSHOT.encodeToString(
                    ListSerializer(PushedJournalEntry.serializer()),
                    firstBatch.map { it.entry },
                )
            metaDaos.inFlightBatchDao.upsert(
                SyncInFlightBatchEntity(
                    idempotencyKey = idempotencyKey,
                    requestBodyJson = rawBody,
                    cursorUsed = completedCursor,
                    entriesJson = entriesJson,
                    createdAt = nowMs,
                ),
            )
        }

        private suspend fun notifySideEffects(effects: SyncPostCommitEffects) {
            if (effects.isEmpty) return
            try {
                sideEffectNotifier.onLocalDataChanged(effects)
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught") _: Exception,
            ) {
                // Reminder/widget side effects are best-effort and must never fail committed sync.
            }
        }

        private sealed interface ResyncAttempt {
            data object Completed : ResyncAttempt

            data object RestartRequired : ResyncAttempt

            data class Failed(
                val result: SyncRunResult,
            ) : ResyncAttempt
        }

        private class CycleStats {
            var needsFollowUpPull: Boolean = false
            var hasRetryableItemFailure: Boolean = false
            var permanentErrorCode: String? = null

            fun recordPushSummary(summary: PushApplySummary) {
                if (summary.appliedCount > 0 || summary.needsFollowUpPull) needsFollowUpPull = true
                if (summary.hasRetryableItemFailure) hasRetryableItemFailure = true
                if (permanentErrorCode == null && summary.permanentErrorCode != null) {
                    permanentErrorCode = summary.permanentErrorCode
                }
            }
        }

        companion object {
            const val MAX_PULL_PAGES_PER_RUN = 50
            const val MAX_PUSH_BATCHES_PER_RUN = 20
            const val MAX_FULL_RESYNC_RESTARTS = 2
            private const val CODE_SYNC_CURSOR_EXPIRED = "SYNC_CURSOR_EXPIRED"
        }
    }

private sealed interface PullOutcome {
    data object Completed : PullOutcome

    data object MorePagesRemaining : PullOutcome

    data class Failed(
        val result: SyncRunResult,
    ) : PullOutcome
}

private suspend fun finishPullOutcome(
    stateStore: SyncEngineStateStore,
    accountId: String,
    outcome: PullOutcome,
): SyncRunResult =
    when (outcome) {
        PullOutcome.Completed -> {
            SyncRunResult.Success
        }

        PullOutcome.MorePagesRemaining -> {
            stateStore.pauseForContinuation(accountId)
            SyncRunResult.Success
        }

        is PullOutcome.Failed -> {
            outcome.result
        }
    }

private fun activeAccountOrNull(
    featureFlags: FeatureFlags,
    baseUrl: String,
    cloudAccountRepository: CloudAccountRepository,
) = if (!featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT) || baseUrl.isBlank()) {
    null
} else {
    cloudAccountRepository.currentAccount.value
}

private sealed interface AuthCallResult<out T> {
    data class Success<out T>(
        val data: T,
    ) : AuthCallResult<T>

    data object CursorExpired : AuthCallResult<Nothing>

    data object Conflict : AuthCallResult<Nothing>

    data object SessionRevoked : AuthCallResult<Nothing>

    data class InvalidRequest(
        val code: String?,
    ) : AuthCallResult<Nothing>

    data class Failure(
        val error: SyncApiError,
    ) : AuthCallResult<Nothing>
}

private suspend fun <T> callAuthenticated(
    authExecutor: CloudAuthenticatedExecutor,
    block: suspend (String) -> SyncApiResult<T>,
): AuthCallResult<T> {
    val authResult =
        authExecutor.executeAuthenticated { token ->
            when (val apiResult = block(token)) {
                is SyncApiResult.Success -> {
                    CloudResult.Success(apiResult)
                }

                is SyncApiResult.Failure -> {
                    if (apiResult.error == SyncApiError.Unauthorized) {
                        CloudResult.Failure(CloudError.SessionRevoked)
                    } else {
                        CloudResult.Success(apiResult)
                    }
                }
            }
        }
    return when (authResult) {
        is CloudResult.Failure -> mapCloudError(authResult.error)
        is CloudResult.Success -> mapApiResult(authResult.data)
    }
}

private fun <T> mapCloudError(error: CloudError): AuthCallResult<T> =
    when (error) {
        CloudError.SessionRevoked,
        CloudError.NotSignedIn,
        CloudError.Disabled,
        -> AuthCallResult.SessionRevoked

        is CloudError.RateLimited -> AuthCallResult.Failure(SyncApiError.RateLimited(error.retryAfterSeconds))

        CloudError.NetworkError -> AuthCallResult.Failure(SyncApiError.NetworkError)

        is CloudError.ServerError -> AuthCallResult.Failure(SyncApiError.ServerError(error.statusCode, error.code))

        else -> AuthCallResult.Failure(SyncApiError.NetworkError)
    }

private fun <T> mapApiResult(result: SyncApiResult<T>): AuthCallResult<T> =
    when (result) {
        is SyncApiResult.Success -> {
            AuthCallResult.Success(result.data)
        }

        is SyncApiResult.Failure -> {
            when (val err = result.error) {
                SyncApiError.CursorExpired -> AuthCallResult.CursorExpired
                SyncApiError.Conflict -> AuthCallResult.Conflict
                SyncApiError.Unauthorized -> AuthCallResult.SessionRevoked
                is SyncApiError.InvalidRequest -> AuthCallResult.InvalidRequest(err.code)
                else -> AuthCallResult.Failure(err)
            }
        }
    }

private class SyncEngineStateStore(
    private val metaDaos: SyncMetaDaos,
    private val localApplier: SyncLocalApplier,
    private val syncScheduler: SyncScheduler,
) {
    suspend fun prepareAccountState(
        accountId: String,
        nowMs: Long,
    ) {
        val existing = metaDaos.syncStateDao.get()
        if (existing?.accountId != null && existing.accountId != accountId) {
            localApplier.clearSyncState()
        }
        val current = metaDaos.syncStateDao.get() ?: SyncStateEntity(accountId = accountId)
        metaDaos.syncStateDao.upsert(
            current.copy(accountId = accountId, status = SyncStateEntity.STATUS_SYNCING, lastAttemptAt = nowMs),
        )
    }

    suspend fun beginFullResync(accountId: String) {
        metaDaos.stagingDao.deleteAll()
        val current = metaDaos.syncStateDao.get() ?: SyncStateEntity(accountId = accountId)
        metaDaos.syncStateDao.upsert(
            current.copy(
                accountId = accountId,
                completedCursor = null,
                pendingPullCursor = null,
                pendingPullIsFullResync = true,
            ),
        )
    }

    suspend fun pauseForContinuation(accountId: String) {
        val current = metaDaos.syncStateDao.get() ?: SyncStateEntity(accountId = accountId)
        metaDaos.syncStateDao.upsert(current.copy(accountId = accountId, status = SyncStateEntity.STATUS_IDLE))
    }

    suspend fun resetStuckSyncing(accountId: String) {
        val current = metaDaos.syncStateDao.get()
        if (current != null && current.accountId == accountId && current.status == SyncStateEntity.STATUS_SYNCING) {
            val restoredStatus =
                if (current.lastErrorKind != null) SyncStateEntity.STATUS_FAILED else SyncStateEntity.STATUS_IDLE
            metaDaos.syncStateDao.upsert(current.copy(status = restoredStatus))
        }
    }

    suspend fun finalizeSuccess(
        accountId: String,
        nowMs: Long,
        permanentCode: String?,
    ) {
        val current = metaDaos.syncStateDao.get() ?: SyncStateEntity(accountId = accountId)
        metaDaos.syncStateDao.upsert(
            current.copy(
                accountId = accountId,
                lastSuccessfulSyncAt = nowMs,
                status = if (permanentCode == null) SyncStateEntity.STATUS_IDLE else SyncStateEntity.STATUS_FAILED,
                lastErrorKind = permanentCode?.let { SyncFailureKind.PERMANENT_REJECTION.name },
                lastErrorCode = permanentCode,
                consecutiveFailures = 0,
                nextRetryAfterMillis = null,
            ),
        )
    }

    suspend fun handleSessionRevoked(): SyncRunResult.PermanentFailure {
        localApplier.clearSyncState()
        syncScheduler.cancelAll()
        return SyncRunResult.PermanentFailure(SyncFailureInfo(SyncFailureKind.AUTH, CODE_UNAUTHORIZED))
    }

    suspend fun mapNonSuccessCall(
        accountId: String,
        nowMs: Long,
        call: AuthCallResult<*>,
    ): SyncRunResult =
        when (call) {
            is AuthCallResult.SessionRevoked -> {
                handleSessionRevoked()
            }

            is AuthCallResult.Failure -> {
                handleSyncApiError(accountId, nowMs, call.error)
            }

            is AuthCallResult.Conflict -> {
                failPermanent(accountId, SyncFailureInfo(SyncFailureKind.CONFLICT, CODE_CONFLICT))
            }

            is AuthCallResult.InvalidRequest -> {
                failPermanent(accountId, SyncFailureInfo(SyncFailureKind.PERMANENT_REJECTION, call.code))
            }

            else -> {
                failRetryable(accountId, nowMs, SyncFailureInfo(SyncFailureKind.UNKNOWN))
            }
        }

    suspend fun handleSyncApiError(
        accountId: String,
        nowMs: Long,
        error: SyncApiError,
    ): SyncRunResult =
        when (error) {
            SyncApiError.Disabled -> {
                SyncRunResult.Skipped
            }

            SyncApiError.Unauthorized -> {
                handleSessionRevoked()
            }

            SyncApiError.CursorExpired -> {
                beginFullResync(accountId)
                failRetryable(accountId, nowMs, SyncFailureInfo(SyncFailureKind.SERVER, CODE_SYNC_CURSOR_EXPIRED))
            }

            SyncApiError.Conflict -> {
                failPermanent(accountId, SyncFailureInfo(SyncFailureKind.CONFLICT, CODE_CONFLICT))
            }

            SyncApiError.Forbidden -> {
                failPermanent(accountId, SyncFailureInfo(SyncFailureKind.AUTH, CODE_FORBIDDEN))
            }

            is SyncApiError.RateLimited -> {
                failRetryable(
                    accountId,
                    nowMs,
                    SyncFailureInfo(SyncFailureKind.RATE_LIMITED, CODE_RATE_LIMITED, error.retryAfterSeconds),
                )
            }

            is SyncApiError.InvalidRequest -> {
                failPermanent(accountId, SyncFailureInfo(SyncFailureKind.PERMANENT_REJECTION, error.code))
            }

            is SyncApiError.ServerError -> {
                val info = SyncFailureInfo(SyncFailureKind.SERVER, error.code)
                if (error.retryable) failRetryable(accountId, nowMs, info) else failPermanent(accountId, info)
            }

            SyncApiError.NetworkError -> {
                failRetryable(accountId, nowMs, SyncFailureInfo(SyncFailureKind.NETWORK))
            }
        }

    suspend fun failRetryable(
        accountId: String,
        nowMs: Long,
        failure: SyncFailureInfo,
    ): SyncRunResult.RetryableFailure {
        val current = metaDaos.syncStateDao.get() ?: SyncStateEntity(accountId = accountId)
        val retryAfterMs = failure.retryAfterSeconds?.let { nowMs + it * MILLIS_PER_SECOND }
        metaDaos.syncStateDao.upsert(
            current.copy(
                accountId = accountId,
                status = SyncStateEntity.STATUS_FAILED,
                lastErrorKind = failure.kind.name,
                lastErrorCode = failure.errorCode,
                consecutiveFailures = current.consecutiveFailures + 1,
                nextRetryAfterMillis = retryAfterMs,
            ),
        )
        return SyncRunResult.RetryableFailure(failure)
    }

    suspend fun failPermanent(
        accountId: String,
        failure: SyncFailureInfo,
    ): SyncRunResult.PermanentFailure {
        val current = metaDaos.syncStateDao.get() ?: SyncStateEntity(accountId = accountId)
        metaDaos.syncStateDao.upsert(
            current.copy(
                accountId = accountId,
                status = SyncStateEntity.STATUS_FAILED,
                lastErrorKind = failure.kind.name,
                lastErrorCode = failure.errorCode,
                consecutiveFailures = current.consecutiveFailures + 1,
                nextRetryAfterMillis = null,
            ),
        )
        return SyncRunResult.PermanentFailure(failure)
    }

    companion object {
        private const val MILLIS_PER_SECOND = 1_000L
        private const val CODE_CONFLICT = "CONFLICT"
        private const val CODE_UNAUTHORIZED = "UNAUTHORIZED"
        private const val CODE_FORBIDDEN = "FORBIDDEN"
        private const val CODE_RATE_LIMITED = "RATE_LIMITED"
        private const val CODE_SYNC_CURSOR_EXPIRED = "SYNC_CURSOR_EXPIRED"
    }
}

private fun CloudActivityLogStore.recordSyncResult(result: SyncRunResult) {
    when (result) {
        SyncRunResult.Success -> {
            recordAppLog(CloudLogLevel.INFO, "SyncEngine", "Sync completed successfully")
        }

        SyncRunResult.Skipped -> {
            recordAppLog(CloudLogLevel.INFO, "SyncEngine", "Sync skipped")
        }

        is SyncRunResult.RetryableFailure -> {
            val code =
                result.failure.errorCode
                    ?.let { " code=$it" }
                    .orEmpty()
            recordAppLog(
                CloudLogLevel.WARN,
                "SyncEngine",
                "Sync retryable failure kind=${result.failure.kind.name}$code",
            )
        }

        is SyncRunResult.PermanentFailure -> {
            val code =
                result.failure.errorCode
                    ?.let { " code=$it" }
                    .orEmpty()
            recordAppLog(
                CloudLogLevel.ERROR,
                "SyncEngine",
                "Sync permanent failure kind=${result.failure.kind.name}$code",
            )
        }
    }
}
