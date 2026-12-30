package com.mandrecode.tempo.features.cloud.presentation

import android.net.Uri
import androidx.annotation.StringRes
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudRestoreState
import com.mandrecode.tempo.features.cloud.domain.model.GoogleIdTokenCredential
import com.mandrecode.tempo.features.cloud.domain.model.GoogleSignInPurpose
import com.mandrecode.tempo.features.cloud.domain.model.GoogleSignInResult
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.sync.domain.model.SyncStatusSnapshot
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlin.time.Instant

/** Pending cloud opt-in action awaiting confirmation in the pre-activation disclosure dialog (#295). */
enum class PendingActivationAction {
    CREATE_ANONYMOUS,
    SIGN_IN_GOOGLE,
}

/**
 * MVI contract for the opt-in Anonymous Cloud Account and Sync Settings screen (#290–#295).
 */
object CloudAccountContract {
    data class UiState(
        val isLoading: Boolean = false,
        val isBusy: Boolean = false,
        val account: CloudAccount? = null,
        val linkedProviders: ImmutableList<IdentityProvider> = persistentListOf(),
        val devices: ImmutableList<CloudDevice> = persistentListOf(),
        val devicesUpdatedAt: Instant? = null,
        val isDevicesRefreshOffline: Boolean = false,
        val pendingRevokeDeviceId: String? = null,
        val pendingActivationAction: PendingActivationAction? = null,
        val showMergeConfirmDialog: Boolean = false,
        val showSignOutConfirmDialog: Boolean = false,
        val isSigningOut: Boolean = false,
        val showDeleteConfirmDialog: Boolean = false,
        val isDeletingAccount: Boolean = false,
        val isExportingData: Boolean = false,
        val syncStatus: SyncStatusSnapshot = SyncStatusSnapshot(),
        val isServerConfigured: Boolean = true,
        @param:StringRes val errorMessageRes: Int? = null,
        val isSessionExpired: Boolean = false,
        val transferProtectionStatus: TransferProtectionStatus = TransferProtectionStatus.UNAVAILABLE,
        val restoreState: CloudRestoreState = CloudRestoreState.Unknown,
    ) {
        val isGoogleLinked: Boolean get() = IdentityProvider.GOOGLE in linkedProviders
        val localDisplayLabel: String? get() = account?.localDisplayLabel
    }

    sealed interface UiEvent {
        data object CreateAccountClicked : UiEvent

        data object LinkGoogleClicked : UiEvent

        data object SignInWithGoogleClicked : UiEvent

        data object ActivationConfirmed : UiEvent

        data object ActivationDismissed : UiEvent

        data object PrivacyPolicyClicked : UiEvent

        data object SyncNowClicked : UiEvent

        data class GoogleCredentialReceived(
            val purpose: GoogleSignInPurpose,
            val credential: GoogleIdTokenCredential,
        ) : UiEvent

        data class GoogleSignInFailed(
            val result: GoogleSignInResult,
        ) : UiEvent

        data object MergeConfirmed : UiEvent

        data object MergeDismissed : UiEvent

        data object RefreshDevicesClicked : UiEvent

        data class RevokeDeviceClicked(
            val deviceId: String,
        ) : UiEvent

        data object RevokeDeviceConfirmed : UiEvent

        data object RevokeDeviceDismissed : UiEvent

        data object DismissError : UiEvent

        data object ExportCloudDataClicked : UiEvent

        data class ExportDestinationPicked(
            val uri: Uri,
        ) : UiEvent

        data object ExportCancelled : UiEvent

        data object SignOutClicked : UiEvent

        data object SignOutConfirmed : UiEvent

        data object SignOutDismissed : UiEvent

        data object DeleteAccountClicked : UiEvent

        data object DeleteAccountConfirmed : UiEvent

        data object DeleteAccountDismissed : UiEvent
    }

    sealed interface UiEffect {
        data class ShowMessage(
            @param:StringRes val messageRes: Int,
        ) : UiEffect

        data class RequestGoogleIdToken(
            val purpose: GoogleSignInPurpose,
        ) : UiEffect

        data class LaunchCloudExportPicker(
            val suggestedFileName: String,
        ) : UiEffect

        data object OpenPrivacyPolicy : UiEffect
    }
}
