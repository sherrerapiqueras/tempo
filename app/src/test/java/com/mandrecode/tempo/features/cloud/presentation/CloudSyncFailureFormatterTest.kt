package com.mandrecode.tempo.features.cloud.presentation

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureInfo
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureKind
import org.junit.Test

class CloudSyncFailureFormatterTest {
    @Test
    fun `maps every SyncFailureKind and known error code to actionable localized string`() {
        assertThat(SyncFailureInfo(SyncFailureKind.NETWORK).toActionableMessageRes())
            .isEqualTo(R.string.cloud_sync_error_network)
        assertThat(SyncFailureInfo(SyncFailureKind.RATE_LIMITED).toActionableMessageRes())
            .isEqualTo(R.string.cloud_sync_error_rate_limited)
        assertThat(SyncFailureInfo(SyncFailureKind.SERVER, "SYNC_CURSOR_EXPIRED").toActionableMessageRes())
            .isEqualTo(R.string.cloud_sync_error_cursor_expired)
        assertThat(SyncFailureInfo(SyncFailureKind.SERVER, "INTERNAL_ERROR").toActionableMessageRes())
            .isEqualTo(R.string.cloud_sync_error_server)
        assertThat(SyncFailureInfo(SyncFailureKind.AUTH, "FORBIDDEN").toActionableMessageRes())
            .isEqualTo(R.string.cloud_sync_error_forbidden)
        assertThat(SyncFailureInfo(SyncFailureKind.AUTH, "UNAUTHORIZED").toActionableMessageRes())
            .isEqualTo(R.string.cloud_sync_error_auth)
        assertThat(SyncFailureInfo(SyncFailureKind.CONFLICT).toActionableMessageRes())
            .isEqualTo(R.string.cloud_sync_error_conflict)
        assertThat(SyncFailureInfo(SyncFailureKind.PERMANENT_REJECTION, "VALIDATION_FAILED").toActionableMessageRes())
            .isEqualTo(R.string.cloud_sync_error_permanent_rejection)
        assertThat(SyncFailureInfo(SyncFailureKind.UNKNOWN).toActionableMessageRes())
            .isEqualTo(R.string.cloud_sync_error_unknown)
        assertThat((null as SyncFailureInfo?).toActionableMessageRes())
            .isEqualTo(R.string.cloud_sync_error_unknown)
    }
}
