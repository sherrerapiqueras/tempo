package com.mandrecode.tempo.features.cloud.presentation

import androidx.annotation.StringRes
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureInfo
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureKind

private const val CODE_SYNC_CURSOR_EXPIRED = "SYNC_CURSOR_EXPIRED"
private const val CODE_FORBIDDEN = "FORBIDDEN"

/**
 * Maps privacy-safe [SyncFailureInfo] to an actionable localized string resource.
 * Never displays task titles, category names, cursors, tokens, idempotency keys, or account IDs.
 */
@StringRes
internal fun SyncFailureInfo?.toActionableMessageRes(): Int =
    when (this?.kind) {
        SyncFailureKind.NETWORK -> {
            R.string.cloud_sync_error_network
        }

        SyncFailureKind.RATE_LIMITED -> {
            R.string.cloud_sync_error_rate_limited
        }

        SyncFailureKind.SERVER -> {
            if (errorCode == CODE_SYNC_CURSOR_EXPIRED) {
                R.string.cloud_sync_error_cursor_expired
            } else {
                R.string.cloud_sync_error_server
            }
        }

        SyncFailureKind.AUTH -> {
            if (errorCode == CODE_FORBIDDEN) {
                R.string.cloud_sync_error_forbidden
            } else {
                R.string.cloud_sync_error_auth
            }
        }

        SyncFailureKind.CONFLICT -> {
            R.string.cloud_sync_error_conflict
        }

        SyncFailureKind.PERMANENT_REJECTION -> {
            R.string.cloud_sync_error_permanent_rejection
        }

        SyncFailureKind.UNKNOWN,
        null,
        -> {
            R.string.cloud_sync_error_unknown
        }
    }
