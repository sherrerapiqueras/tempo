package com.mandrecode.tempo.features.sync.data.repository

import com.mandrecode.tempo.core.data.local.dao.PendingChangeDao
import com.mandrecode.tempo.core.data.local.dao.SyncStateDao
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureInfo
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureKind
import com.mandrecode.tempo.features.sync.domain.model.SyncStatus
import com.mandrecode.tempo.features.sync.domain.model.SyncStatusSnapshot
import com.mandrecode.tempo.features.sync.domain.repository.SyncStatusRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Instant

@Singleton
class SyncStatusRepositoryImpl internal constructor(
    syncStateDao: SyncStateDao,
    pendingChangeDao: PendingChangeDao,
    scope: CoroutineScope,
) : SyncStatusRepository {
    @Inject
    constructor(
        syncStateDao: SyncStateDao,
        pendingChangeDao: PendingChangeDao,
    ) : this(
        syncStateDao = syncStateDao,
        pendingChangeDao = pendingChangeDao,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    override val status: StateFlow<SyncStatusSnapshot> =
        combine(
            syncStateDao.observe(),
            pendingChangeDao.observeCount(),
        ) { state, pendingCount ->
            val status =
                state?.status?.let { raw -> runCatching { SyncStatus.valueOf(raw) }.getOrNull() }
                    ?: SyncStatus.IDLE
            val failure =
                state?.lastErrorKind?.let { rawKind ->
                    val kind = runCatching { SyncFailureKind.valueOf(rawKind) }.getOrNull() ?: SyncFailureKind.UNKNOWN
                    SyncFailureInfo(kind = kind, errorCode = state.lastErrorCode)
                }
            SyncStatusSnapshot(
                status = status,
                lastSuccessfulSyncAt = state?.lastSuccessfulSyncAt?.let(Instant::fromEpochMilliseconds),
                lastAttemptAt = state?.lastAttemptAt?.let(Instant::fromEpochMilliseconds),
                pendingChangeCount = pendingCount,
                consecutiveFailures = state?.consecutiveFailures ?: 0,
                lastFailure = failure,
            )
        }.stateIn(
            scope = scope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = SyncStatusSnapshot(),
        )

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
