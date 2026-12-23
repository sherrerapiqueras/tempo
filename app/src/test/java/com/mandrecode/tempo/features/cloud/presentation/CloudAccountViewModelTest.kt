package com.mandrecode.tempo.features.cloud.presentation

import android.net.Uri
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.cloud.domain.model.AccountLinkResult
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccountSummary
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudRestoreState
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.model.GoogleIdTokenCredential
import com.mandrecode.tempo.features.cloud.domain.model.GoogleSignInPurpose
import com.mandrecode.tempo.features.cloud.domain.model.GoogleSignInResult
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.model.LinkOutcome
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.cloud.domain.usecase.CreateAnonymousAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.DeleteCloudAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ExportCloudDataUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.GetCloudAccountSummaryUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.LinkGoogleAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ListCloudDevicesUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudRestoreStateUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveTransferProtectionStatusUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.RefreshTransferProtectionStatusUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.RevokeCloudDeviceUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.SignInWithGoogleUseCase
import com.mandrecode.tempo.infrastructure.backup.BackupFileDataSource
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class CloudAccountViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val sampleAccount = CloudAccount(accountId = "acc-1", deviceId = "dev-1")
    private val sampleTime = Instant.parse("2026-12-22T20:00:00Z")
    private val currentDevice =
        CloudDevice(id = "dev-1", createdAt = sampleTime, lastSeenAt = sampleTime, isCurrent = true)
    private val otherDevice =
        CloudDevice(id = "dev-2", createdAt = sampleTime, lastSeenAt = sampleTime, isCurrent = false)

    private lateinit var accountFlow: MutableStateFlow<CloudAccount?>
    private lateinit var restoreStateFlow: MutableStateFlow<CloudRestoreState>
    private lateinit var protectionStatusFlow: MutableStateFlow<TransferProtectionStatus>
    private lateinit var observeAccount: ObserveCloudAccountUseCase
    private lateinit var observeRestoreState: ObserveCloudRestoreStateUseCase
    private lateinit var observeProtectionStatus: ObserveTransferProtectionStatusUseCase
    private lateinit var refreshProtectionStatus: RefreshTransferProtectionStatusUseCase
    private lateinit var createAccount: CreateAnonymousAccountUseCase
    private lateinit var getAccountSummary: GetCloudAccountSummaryUseCase
    private lateinit var linkGoogleAccount: LinkGoogleAccountUseCase
    private lateinit var signInWithGoogle: SignInWithGoogleUseCase
    private lateinit var listDevices: ListCloudDevicesUseCase
    private lateinit var revokeDevice: RevokeCloudDeviceUseCase
    private lateinit var exportCloudData: ExportCloudDataUseCase
    private lateinit var deleteCloudAccount: DeleteCloudAccountUseCase
    private lateinit var backupFileDataSource: BackupFileDataSource

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        accountFlow = MutableStateFlow(null)
        restoreStateFlow = MutableStateFlow(CloudRestoreState.Unknown)
        protectionStatusFlow = MutableStateFlow(TransferProtectionStatus.UNAVAILABLE)
        observeAccount = mockk { every { this@mockk.invoke() } returns accountFlow }
        observeRestoreState = mockk { every { this@mockk.invoke() } returns restoreStateFlow }
        observeProtectionStatus = mockk { every { this@mockk.invoke() } returns protectionStatusFlow }
        refreshProtectionStatus = mockk(relaxed = true)
        createAccount = mockk(relaxed = true)
        getAccountSummary =
            mockk {
                coEvery { this@mockk.invoke() } returns
                    CloudResult.Success(
                        CloudAccountSummary(
                            accountId = "acc-1",
                            createdAt = sampleTime,
                            linkedProviders = emptyList(),
                            deviceCount = 1,
                        ),
                    )
            }
        linkGoogleAccount = mockk(relaxed = true)
        signInWithGoogle = mockk(relaxed = true)
        listDevices = mockk(relaxed = true)
        revokeDevice = mockk(relaxed = true)
        exportCloudData = mockk(relaxed = true)
        deleteCloudAccount = mockk(relaxed = true)
        backupFileDataSource = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): CloudAccountViewModel =
        CloudAccountViewModel(
            observeCloudAccount = observeAccount,
            createAnonymousAccount = createAccount,
            getCloudAccountSummary = getAccountSummary,
            linkGoogleAccount = linkGoogleAccount,
            signInWithGoogle = signInWithGoogle,
            listCloudDevices = listDevices,
            revokeCloudDevice = revokeDevice,
            exportCloudData = exportCloudData,
            deleteCloudAccount = deleteCloudAccount,
            backupFileDataSource = backupFileDataSource,
            observeCloudRestoreState = observeRestoreState,
            observeTransferProtectionStatus = observeProtectionStatus,
            refreshTransferProtectionStatus = refreshProtectionStatus,
        )

    @Test
    fun givenNoAccount_whenInitialized_thenDoesNotLoadDevicesAndRefreshesProtectionStatus() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.account).isNull()
            assertThat(viewModel.uiState.value.devices).isEmpty()
            coVerify(exactly = 0) { listDevices() }
            coVerify(exactly = 1) { refreshProtectionStatus() }
        }

    @Test
    fun givenProtectionAndRestoreStateChanges_whenObserved_thenUpdatesUiStateAndNavigatesToDriveBackup() =
        runTest {
            val restored =
                CloudRestoreState.RestoredWithoutLocalData(
                    account = sampleAccount,
                    driveBackupAvailable = true,
                )
            val viewModel = createViewModel()
            advanceUntilIdle()

            protectionStatusFlow.value = TransferProtectionStatus.LOCAL_ONLY_NO_DEVICE_LOCK
            restoreStateFlow.value = restored
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.transferProtectionStatus)
                .isEqualTo(TransferProtectionStatus.LOCAL_ONLY_NO_DEVICE_LOCK)
            assertThat(viewModel.uiState.value.restoreState).isEqualTo(restored)

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.OpenDriveRestoreClicked)
                advanceUntilIdle()

                assertThat(awaitItem()).isEqualTo(CloudAccountContract.UiEffect.NavigateToDriveBackup)
            }
        }

    @Test
    fun givenOptIn_whenCreateAccountClicked_thenCreatesAccountAndLoadsDevices() =
        runTest {
            coEvery { createAccount() } coAnswers {
                accountFlow.value = sampleAccount
                CloudResult.Success(sampleAccount)
            }
            coEvery { listDevices() } returns CloudResult.Success(listOf(currentDevice, otherDevice))
            val viewModel = createViewModel()

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.CreateAccountClicked)
                advanceUntilIdle()

                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_created_success),
                )
            }

            assertThat(viewModel.uiState.value.account).isEqualTo(sampleAccount)
            assertThat(viewModel.uiState.value.devices).containsExactly(currentDevice, otherDevice).inOrder()
        }

    @Test
    fun givenExistingAccount_whenRevokingOtherDevice_thenPromptsAndRemovesAfterConfirm() =
        runTest {
            accountFlow.value = sampleAccount
            coEvery { listDevices() } returns CloudResult.Success(listOf(currentDevice, otherDevice))
            coEvery { revokeDevice("dev-2") } returns CloudResult.Success(Unit)
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(CloudAccountContract.UiEvent.RevokeDeviceClicked("dev-1"))
            assertThat(viewModel.uiState.value.pendingRevokeDeviceId).isNull()

            viewModel.onEvent(CloudAccountContract.UiEvent.RevokeDeviceClicked("dev-2"))
            assertThat(viewModel.uiState.value.pendingRevokeDeviceId).isEqualTo("dev-2")

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.RevokeDeviceConfirmed)
                advanceUntilIdle()

                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_revoke_success),
                )
            }

            assertThat(viewModel.uiState.value.devices).containsExactly(currentDevice)
            assertThat(viewModel.uiState.value.pendingRevokeDeviceId).isNull()
        }

    @Test
    fun givenSessionRevokedError_whenRefreshingDevices_thenMarksSessionExpiredAndClearsDevices() =
        runTest {
            accountFlow.value = sampleAccount
            coEvery { listDevices() } returns CloudResult.Failure(CloudError.SessionRevoked)
            val viewModel = createViewModel()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.isSessionExpired).isTrue()
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_session_expired)
            assertThat(viewModel.uiState.value.devices).isEmpty()

            viewModel.onEvent(CloudAccountContract.UiEvent.DismissError)
            assertThat(viewModel.uiState.value.errorMessageRes).isNull()
        }

    @Test
    fun givenCloudErrors_whenCreatingAccount_thenMapsToExpectedStringResources() =
        runTest {
            val cases =
                listOf(
                    CloudError.Disabled to R.string.cloud_account_error_disabled,
                    CloudError.DeviceNotFound to R.string.cloud_account_error_not_found,
                    CloudError.InvalidRequest to R.string.cloud_account_error_unexpected,
                    CloudError.RateLimited(10) to R.string.cloud_account_error_rate_limited,
                    CloudError.ServerError(500) to R.string.cloud_account_error_unexpected,
                    CloudError.NetworkError to R.string.cloud_account_error_network,
                )
            val viewModel = createViewModel()

            cases.forEach { (error, expectedRes) ->
                coEvery { createAccount() } returns CloudResult.Failure(error)
                viewModel.onEvent(CloudAccountContract.UiEvent.CreateAccountClicked)
                advanceUntilIdle()

                assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(expectedRes)
            }
        }

    @Test
    fun givenUnlinkedAccount_whenLinkGoogleSucceeds_thenUpdatesLinkedProvidersAndEmitsEffect() =
        runTest {
            accountFlow.value = sampleAccount
            val cred = GoogleIdTokenCredential(idToken = "id-tok", displayLabel = "Sergio", rawNonce = "nonce-link")
            coEvery { listDevices() } returns CloudResult.Success(listOf(currentDevice))
            coEvery { linkGoogleAccount("id-tok", "Sergio", false, "nonce-link") } returns
                CloudResult.Success(
                    AccountLinkResult(
                        outcome = LinkOutcome.LINKED,
                        accountId = "acc-1",
                        linkedProviders = listOf(IdentityProvider.GOOGLE),
                    ),
                )
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.LinkGoogleClicked)
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.RequestGoogleIdToken(GoogleSignInPurpose.LINK),
                )

                viewModel.onEvent(CloudAccountContract.UiEvent.GoogleCredentialReceived(GoogleSignInPurpose.LINK, cred))
                advanceUntilIdle()

                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_link_success),
                )
            }

            assertThat(viewModel.uiState.value.isGoogleLinked).isTrue()
            assertThat(viewModel.uiState.value.isBusy).isFalse()
        }

    @Test
    fun givenMergeRequired_whenUserDismissesThenConfirms_thenRetriesWithConfirmMergeTrue() =
        runTest {
            accountFlow.value = sampleAccount
            val cred = GoogleIdTokenCredential(idToken = "id-tok", displayLabel = "Sergio", rawNonce = "nonce-merge")
            coEvery { listDevices() } returns CloudResult.Success(listOf(currentDevice))
            coEvery { linkGoogleAccount("id-tok", "Sergio", false, "nonce-merge") } returns
                CloudResult.Success(AccountLinkResult(outcome = LinkOutcome.MERGE_REQUIRED))
            coEvery { linkGoogleAccount("id-tok", "Sergio", true, "nonce-merge") } coAnswers {
                coEvery { getAccountSummary() } returns
                    CloudResult.Success(
                        CloudAccountSummary(
                            accountId = "acc-target",
                            createdAt = sampleTime,
                            linkedProviders = listOf(IdentityProvider.GOOGLE),
                            deviceCount = 1,
                        ),
                    )
                CloudResult.Success(
                    AccountLinkResult(
                        outcome = LinkOutcome.MERGED,
                        accountId = "acc-target",
                        linkedProviders = listOf(IdentityProvider.GOOGLE),
                    ),
                )
            }
            val viewModel = createViewModel()
            advanceUntilIdle()

            // First trigger -> merge dialog opens -> cancel clears pending credential without retrying.
            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleCredentialReceived(GoogleSignInPurpose.LINK, cred))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.showMergeConfirmDialog).isTrue()
            assertThat(viewModel.uiState.value.isBusy).isFalse()

            viewModel.onEvent(CloudAccountContract.UiEvent.MergeDismissed)
            assertThat(viewModel.uiState.value.showMergeConfirmDialog).isFalse()
            coVerify(exactly = 0) { linkGoogleAccount("id-tok", "Sergio", true, "nonce-merge") }

            // Second trigger -> confirm -> retries with confirmMerge = true.
            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleCredentialReceived(GoogleSignInPurpose.LINK, cred))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.showMergeConfirmDialog).isTrue()

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.MergeConfirmed)
                advanceUntilIdle()

                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_merged_success),
                )
            }

            assertThat(viewModel.uiState.value.showMergeConfirmDialog).isFalse()
            assertThat(viewModel.uiState.value.isGoogleLinked).isTrue()
            coVerify(exactly = 1) { linkGoogleAccount("id-tok", "Sergio", true, "nonce-merge") }
        }

    @Test
    fun givenOptedOut_whenSignInWithGoogleCancelledOrFails_thenUpdatesErrorStateCleanly() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()
            coVerify(exactly = 0) { getAccountSummary() }

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.SignInWithGoogleClicked)
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.RequestGoogleIdToken(GoogleSignInPurpose.SIGN_IN),
                )
            }
            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleSignInFailed(GoogleSignInResult.Cancelled))
            assertThat(viewModel.uiState.value.isBusy).isFalse()
            assertThat(viewModel.uiState.value.errorMessageRes).isNull()

            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleSignInFailed(GoogleSignInResult.NoCredential))
            assertThat(viewModel.uiState.value.errorMessageRes)
                .isEqualTo(R.string.cloud_account_error_sign_in_no_credential)
            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleSignInFailed(GoogleSignInResult.NotConfigured))
            assertThat(viewModel.uiState.value.errorMessageRes)
                .isEqualTo(R.string.cloud_account_error_sign_in_not_configured)
            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleSignInFailed(GoogleSignInResult.Failed))
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_error_sign_in_failed)

            coEvery { signInWithGoogle("missing-tok", null, null) } returns
                CloudResult.Failure(CloudError.AccountNotFound)
            viewModel.onEvent(
                CloudAccountContract.UiEvent.GoogleCredentialReceived(
                    GoogleSignInPurpose.SIGN_IN,
                    GoogleIdTokenCredential("missing-tok"),
                ),
            )
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.errorMessageRes)
                .isEqualTo(R.string.cloud_account_error_account_not_found)
        }

    @Test
    fun givenOptedOut_whenSignInWithGoogleSucceeds_thenLoadsSummaryAndDevices() =
        runTest {
            val recovered = sampleAccount.copy(accountId = "acc-recovered", localDisplayLabel = "Sergio")
            val cred = GoogleIdTokenCredential(idToken = "id-tok", displayLabel = "Sergio", rawNonce = "nonce-signin")
            coEvery { signInWithGoogle("id-tok", "Sergio", "nonce-signin") } coAnswers {
                accountFlow.value = recovered
                CloudResult.Success(recovered)
            }
            coEvery { getAccountSummary() } returns
                CloudResult.Success(
                    CloudAccountSummary(
                        accountId = "acc-recovered",
                        createdAt = sampleTime,
                        linkedProviders = listOf(IdentityProvider.GOOGLE),
                        deviceCount = 2,
                    ),
                )
            coEvery { listDevices() } returns CloudResult.Success(listOf(currentDevice, otherDevice))

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.uiEffect.test {
                viewModel.onEvent(
                    CloudAccountContract.UiEvent.GoogleCredentialReceived(GoogleSignInPurpose.SIGN_IN, cred),
                )
                advanceUntilIdle()

                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_sign_in_success),
                )
            }
            assertThat(viewModel.uiState.value.account).isEqualTo(recovered)
            assertThat(viewModel.uiState.value.isGoogleLinked).isTrue()
            assertThat(viewModel.uiState.value.localDisplayLabel).isEqualTo("Sergio")
            assertThat(viewModel.uiState.value.devices).hasSize(2)
        }

    @Test
    fun givenAlreadyLinkedSwitchedAndLinkFailure_whenLinking_thenHandlesAllBranchesCleanly() =
        runTest {
            accountFlow.value = sampleAccount
            val cred = GoogleIdTokenCredential(idToken = "tok", displayLabel = "Sergio")
            coEvery { listDevices() } returns CloudResult.Success(listOf(currentDevice))
            coEvery { linkGoogleAccount("tok", "Sergio", false, null) } returns
                CloudResult.Success(
                    AccountLinkResult(LinkOutcome.ALREADY_LINKED, "acc-1", listOf(IdentityProvider.GOOGLE)),
                )
            val viewModel = createViewModel()
            advanceUntilIdle()

            // MergeConfirmed with no pending credential is a safe no-op.
            viewModel.onEvent(CloudAccountContract.UiEvent.MergeConfirmed)
            assertThat(viewModel.uiState.value.showMergeConfirmDialog).isFalse()

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.GoogleCredentialReceived(GoogleSignInPurpose.LINK, cred))
                advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_already_linked),
                )
            }

            coEvery { linkGoogleAccount("tok", "Sergio", false, null) } returns
                CloudResult.Success(
                    AccountLinkResult(LinkOutcome.SWITCHED, "acc-2", listOf(IdentityProvider.GOOGLE)),
                )
            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.GoogleCredentialReceived(GoogleSignInPurpose.LINK, cred))
                advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_switched_success),
                )
            }

            coEvery { linkGoogleAccount("tok", "Sergio", false, null) } returns
                CloudResult.Failure(CloudError.ProviderUnavailable)
            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleCredentialReceived(GoogleSignInPurpose.LINK, cred))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.errorMessageRes)
                .isEqualTo(R.string.cloud_account_error_provider_unavailable)
        }

    @Test
    fun givenActiveAccount_whenExportingCloudDataCancelledOrWriteFails_thenClearsPendingExportJson() =
        runTest {
            accountFlow.value = sampleAccount
            val rawJson = """{"exportVersion":1}"""
            val uri = mockk<Uri>()
            coEvery { listDevices() } returns CloudResult.Success(listOf(currentDevice))
            coEvery { exportCloudData() } returns CloudResult.Success(rawJson)
            val viewModel = createViewModel()
            advanceUntilIdle()

            // Cancel flow clears pending export payload.
            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.ExportCloudDataClicked)
                advanceUntilIdle()

                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.LaunchCloudExportPicker("tempo-cloud-export.json"),
                )
            }
            viewModel.onEvent(CloudAccountContract.UiEvent.ExportCancelled)
            viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_error_export_write)
            coVerify(exactly = 0) { backupFileDataSource.write(any(), any()) }

            // Failed SAF write clears pending export JSON so stale data does not linger in heap.
            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.ExportCloudDataClicked)
                advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.LaunchCloudExportPicker("tempo-cloud-export.json"),
                )
            }
            coEvery { backupFileDataSource.write(uri, rawJson) } throws java.io.IOException("disk full")
            viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_error_export_write)
            assertThat(viewModel.uiState.value.isBusy).isFalse()

            coEvery { backupFileDataSource.write(uri, rawJson) } returns Unit
            viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_error_export_write)
            coVerify(exactly = 1) { backupFileDataSource.write(uri, rawJson) }
        }

    @Test
    fun givenActiveAccount_whenExportSucceedsOrFetchFails_thenClearsPendingExportJson() =
        runTest {
            accountFlow.value = sampleAccount
            val rawJson = """{"exportVersion":1}"""
            val uri = mockk<Uri>()
            coEvery { listDevices() } returns CloudResult.Success(listOf(currentDevice))
            coEvery { exportCloudData() } returns CloudResult.Success(rawJson)
            coEvery { backupFileDataSource.write(uri, rawJson) } returns Unit
            val viewModel = createViewModel()
            advanceUntilIdle()

            // Fresh export succeeds and clears pending export JSON immediately after write.
            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.ExportCloudDataClicked)
                advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.LaunchCloudExportPicker("tempo-cloud-export.json"),
                )
                viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
                advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_export_success),
                )
            }
            assertThat(viewModel.uiState.value.isBusy).isFalse()
            viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_error_export_write)
            coVerify(exactly = 1) { backupFileDataSource.write(uri, rawJson) }

            // Failed ExportCloudDataClicked clears any previously fetched pendingExportJson.
            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.ExportCloudDataClicked)
                advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.LaunchCloudExportPicker("tempo-cloud-export.json"),
                )
            }
            coEvery { exportCloudData() } returns CloudResult.Failure(CloudError.RateLimited(10))
            viewModel.onEvent(CloudAccountContract.UiEvent.ExportCloudDataClicked)
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_error_rate_limited)
            viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_error_export_write)
            coVerify(exactly = 1) { backupFileDataSource.write(uri, rawJson) }
        }

    @Test
    fun givenCancelledSafWrite_whenExportDestinationPicked_thenClearsPendingExportJsonAndBusyState() =
        runTest {
            accountFlow.value = sampleAccount
            val rawJson = """{"exportVersion":1}"""
            val uri = mockk<Uri>()
            coEvery { listDevices() } returns CloudResult.Success(listOf(currentDevice))
            coEvery { exportCloudData() } returns CloudResult.Success(rawJson)
            coEvery { backupFileDataSource.write(uri, rawJson) } throws CancellationException("picker write cancelled")
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.ExportCloudDataClicked)
                advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.LaunchCloudExportPicker("tempo-cloud-export.json"),
                )
            }

            viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.isBusy).isFalse()
            coEvery { backupFileDataSource.write(uri, rawJson) } returns Unit
            viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_error_export_write)
            coVerify(exactly = 1) { backupFileDataSource.write(uri, rawJson) }
        }

    @Test
    fun givenAccountClearedMidExportFetch_whenExportReturns_thenDoesNotRetainPendingExportJson() =
        runTest {
            accountFlow.value = sampleAccount
            val rawJson = """{"exportVersion":1}"""
            val uri = mockk<Uri>()
            val exportGate = CompletableDeferred<CloudResult<String>>()
            coEvery { listDevices() } returns CloudResult.Success(listOf(currentDevice))
            coEvery { exportCloudData() } coAnswers { exportGate.await() }
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(CloudAccountContract.UiEvent.ExportCloudDataClicked)
            advanceUntilIdle()
            accountFlow.value = null
            exportGate.complete(CloudResult.Success(rawJson))
            advanceUntilIdle()

            viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_error_export_write)
            coVerify(exactly = 0) { backupFileDataSource.write(any(), any()) }
        }

    @Test
    fun givenActiveAccount_whenDeletingAccount_thenHandlesCancelErrorAndSuccessToLocalOnly() =
        runTest {
            accountFlow.value = sampleAccount
            coEvery { listDevices() } returns CloudResult.Success(listOf(currentDevice))
            val viewModel = createViewModel()
            advanceUntilIdle()

            // Open and cancel dialog.
            viewModel.onEvent(CloudAccountContract.UiEvent.DeleteAccountClicked)
            assertThat(viewModel.uiState.value.showDeleteConfirmDialog).isTrue()
            viewModel.onEvent(CloudAccountContract.UiEvent.DeleteAccountDismissed)
            assertThat(viewModel.uiState.value.showDeleteConfirmDialog).isFalse()
            coVerify(exactly = 0) { deleteCloudAccount() }

            // Failure preserves account so user can retry.
            coEvery { deleteCloudAccount() } returns CloudResult.Failure(CloudError.NetworkError)
            viewModel.onEvent(CloudAccountContract.UiEvent.DeleteAccountClicked)
            viewModel.onEvent(CloudAccountContract.UiEvent.DeleteAccountConfirmed)
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.showDeleteConfirmDialog).isFalse()
            assertThat(viewModel.uiState.value.isDeletingAccount).isFalse()
            assertThat(viewModel.uiState.value.isBusy).isFalse()
            assertThat(viewModel.uiState.value.account).isEqualTo(sampleAccount)
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_error_network)

            // Success returns cleanly to local-only mode.
            coEvery { deleteCloudAccount() } coAnswers {
                accountFlow.value = null
                CloudResult.Success(Unit)
            }
            viewModel.onEvent(CloudAccountContract.UiEvent.DeleteAccountClicked)
            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.DeleteAccountConfirmed)
                advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_delete_success),
                )
            }
            assertThat(viewModel.uiState.value.account).isNull()
            assertThat(viewModel.uiState.value.devices).isEmpty()
            assertThat(viewModel.uiState.value.linkedProviders).isEmpty()
            assertThat(viewModel.uiState.value.showDeleteConfirmDialog).isFalse()
            assertThat(viewModel.uiState.value.isDeletingAccount).isFalse()
            assertThat(viewModel.uiState.value.isBusy).isFalse()
        }

    @Test
    fun givenPendingMergeCredential_whenMergeConfirmedTwiceOrNewFlowStarts_thenClearsStaleCredentialEagerly() =
        runTest {
            accountFlow.value = sampleAccount
            val cred = GoogleIdTokenCredential(idToken = "id-tok", displayLabel = "Sergio", rawNonce = "nonce-1")
            val mergeGate = CompletableDeferred<CloudResult<AccountLinkResult>>()
            coEvery { listDevices() } returns CloudResult.Success(listOf(currentDevice))
            coEvery { linkGoogleAccount("id-tok", "Sergio", false, "nonce-1") } returns
                CloudResult.Success(AccountLinkResult(outcome = LinkOutcome.MERGE_REQUIRED))
            coEvery { linkGoogleAccount("id-tok", "Sergio", true, "nonce-1") } coAnswers { mergeGate.await() }
            val viewModel = createViewModel()
            advanceUntilIdle()

            // MergeConfirmed clears pendingMergeCredential immediately before the suspending call completes.
            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleCredentialReceived(GoogleSignInPurpose.LINK, cred))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.showMergeConfirmDialog).isTrue()
            viewModel.onEvent(CloudAccountContract.UiEvent.MergeConfirmed)
            viewModel.onEvent(CloudAccountContract.UiEvent.MergeConfirmed)
            assertThat(viewModel.uiState.value.showMergeConfirmDialog).isFalse()
            mergeGate.complete(CloudResult.Failure(CloudError.NetworkError))
            advanceUntilIdle()
            coVerify(exactly = 1) { linkGoogleAccount("id-tok", "Sergio", true, "nonce-1") }

            // LinkGoogleClicked clears stale pendingMergeCredential.
            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleCredentialReceived(GoogleSignInPurpose.LINK, cred))
            advanceUntilIdle()
            viewModel.onEvent(CloudAccountContract.UiEvent.LinkGoogleClicked)
            assertThat(viewModel.uiState.value.showMergeConfirmDialog).isFalse()
            viewModel.onEvent(CloudAccountContract.UiEvent.MergeConfirmed)
            advanceUntilIdle()
            coVerify(exactly = 1) { linkGoogleAccount("id-tok", "Sergio", true, "nonce-1") }

            // SignInWithGoogleClicked clears stale pendingMergeCredential.
            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleCredentialReceived(GoogleSignInPurpose.LINK, cred))
            advanceUntilIdle()
            viewModel.onEvent(CloudAccountContract.UiEvent.SignInWithGoogleClicked)
            assertThat(viewModel.uiState.value.showMergeConfirmDialog).isFalse()
            viewModel.onEvent(CloudAccountContract.UiEvent.MergeConfirmed)
            advanceUntilIdle()
            coVerify(exactly = 1) { linkGoogleAccount("id-tok", "Sergio", true, "nonce-1") }

            // GoogleSignInFailed (Cancelled) clears stale pendingMergeCredential.
            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleCredentialReceived(GoogleSignInPurpose.LINK, cred))
            advanceUntilIdle()
            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleSignInFailed(GoogleSignInResult.Cancelled))
            assertThat(viewModel.uiState.value.showMergeConfirmDialog).isFalse()
            viewModel.onEvent(CloudAccountContract.UiEvent.MergeConfirmed)
            advanceUntilIdle()
            coVerify(exactly = 1) { linkGoogleAccount("id-tok", "Sergio", true, "nonce-1") }

            // GoogleSignInFailed (Failed) clears stale pendingMergeCredential.
            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleCredentialReceived(GoogleSignInPurpose.LINK, cred))
            advanceUntilIdle()
            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleSignInFailed(GoogleSignInResult.Failed))
            assertThat(viewModel.uiState.value.showMergeConfirmDialog).isFalse()
            viewModel.onEvent(CloudAccountContract.UiEvent.MergeConfirmed)
            advanceUntilIdle()
            coVerify(exactly = 1) { linkGoogleAccount("id-tok", "Sergio", true, "nonce-1") }
        }
}
