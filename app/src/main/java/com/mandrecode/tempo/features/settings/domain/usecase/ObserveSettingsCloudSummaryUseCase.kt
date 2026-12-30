package com.mandrecode.tempo.features.settings.domain.usecase

import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudAccountUseCase
import com.mandrecode.tempo.features.settings.domain.model.SettingsCloudSummary
import com.mandrecode.tempo.features.sync.domain.model.SyncStatus
import com.mandrecode.tempo.features.sync.domain.model.SyncStatusSnapshot
import com.mandrecode.tempo.features.sync.domain.usecase.ObserveSyncStatusUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject

/**
 * Combines feature flag gating, cloud account presence, and sync status into the summary shown
 * in the main Settings › Accounts & sync entry row.
 *
 * When [FeatureFlag.CLOUD_ACCOUNT] is disabled, emits [SettingsCloudSummary.Disabled] without
 * subscribing to account or sync flows.
 */
class ObserveSettingsCloudSummaryUseCase
    @Inject
    constructor(
        private val featureFlags: FeatureFlags,
        private val observeCloudAccount: ObserveCloudAccountUseCase,
        private val observeSyncStatus: ObserveSyncStatusUseCase,
    ) {
        /** Returns the current summary synchronously for initial UI state without flashing. */
        fun current(): SettingsCloudSummary =
            if (!featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)) {
                SettingsCloudSummary.Disabled
            } else {
                mapSummary(observeCloudAccount().value, observeSyncStatus().value)
            }

        operator fun invoke(): Flow<SettingsCloudSummary> =
            if (!featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)) {
                flowOf(SettingsCloudSummary.Disabled)
            } else {
                combine(
                    observeCloudAccount(),
                    observeSyncStatus(),
                    ::mapSummary,
                )
            }

        private fun mapSummary(
            account: CloudAccount?,
            syncSnapshot: SyncStatusSnapshot,
        ): SettingsCloudSummary =
            when {
                account == null -> {
                    SettingsCloudSummary.Inactive
                }

                syncSnapshot.status == SyncStatus.FAILED -> {
                    SettingsCloudSummary.Failed(lastSuccessfulSyncAt = syncSnapshot.lastSuccessfulSyncAt)
                }

                syncSnapshot.status == SyncStatus.SYNCING -> {
                    SettingsCloudSummary.Syncing(lastSuccessfulSyncAt = syncSnapshot.lastSuccessfulSyncAt)
                }

                else -> {
                    SettingsCloudSummary.Active(lastSuccessfulSyncAt = syncSnapshot.lastSuccessfulSyncAt)
                }
            }
    }
