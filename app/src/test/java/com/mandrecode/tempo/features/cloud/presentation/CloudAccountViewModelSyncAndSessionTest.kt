package com.mandrecode.tempo.features.cloud.presentation

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccountSummary
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.usecase.CreateAnonymousAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.DeleteCloudAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ExportCloudDataUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.IsCloudServerConfiguredUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudAccountMetadataUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudRestoreStateUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveTransferProtectionStatusUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.SignInWithGoogleUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.SignOutCloudAccountUseCase
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureInfo
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureKind
import com.mandrecode.tempo.features.sync.domain.model.SyncRunResult
import com.mandrecode.tempo.features.sync.domain.model.SyncStatus
import com.mandrecode.tempo.features.sync.domain.model.SyncStatusSnapshot
import com.mandrecode.tempo.features.sync.domain.usecase.ObserveSyncStatusUseCase
import com.mandrecode.tempo.features.sync.domain.usecase.RequestManualSyncUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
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
class CloudAccountViewModelSyncAndSessionTest {
    private val testDispatcher = StandardTestDispatcher()
    private val sampleAccount = CloudAccount(accountId = "acc-1", deviceId = "dev-1")
    private val sampleTime = Instant.parse("2026-12-22T20:00:00Z")
    private val currentDevice =
        CloudDevice(id = "dev-1", createdAt = sampleTime, lastSeenAt = sampleTime, isCurrent = true)

    private lateinit var accountFlow: MutableStateFlow<CloudAccount?>
    private lateinit var syncStatusFlow: MutableStateFlow<SyncStatusSnapshot>
    private lateinit var createAccount: CreateAnonymousAccountUseCase
    private lateinit var signInWithGoogle: SignInWithGoogleUseCase
    private lateinit var signOutCloudAccount: SignOutCloudAccountUseCase
    private lateinit var requestManualSync: RequestManualSyncUseCase
    private var serverConfigured = true

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        accountFlow = MutableStateFlow(null)
        syncStatusFlow = MutableStateFlow(SyncStatusSnapshot())
        serverConfigured = true
        createAccount = mockk(relaxed = true)
        signInWithGoogle = mockk(relaxed = true)
        signOutCloudAccount = mockk(relaxed = true)
        requestManualSync = mockk { coEvery { this@mockk.invoke() } returns SyncRunResult.Success }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): CloudAccountViewModel =
        CloudAccountViewModel(
            observeCloudAccount =
                mockk<ObserveCloudAccountUseCase> {
                    every { this@mockk.invoke() } returns accountFlow
                },
            observeCloudAccountMetadata =
                mockk<ObserveCloudAccountMetadataUseCase> {
                    every { this@mockk.invoke() } returns MutableStateFlow(null)
                },
            createAnonymousAccount = createAccount,
            getCloudAccountSummary =
                mockk {
                    coEvery { this@mockk.invoke() } returns
                        CloudResult.Success(CloudAccountSummary("acc-1", sampleTime, emptyList(), 1))
                },
            linkGoogleAccount = mockk(relaxed = true),
            signInWithGoogle = signInWithGoogle,
            listCloudDevices =
                mockk {
                    coEvery { this@mockk.invoke() } returns CloudResult.Success(listOf(currentDevice))
                },
            revokeCloudDevice = mockk(relaxed = true),
            observeCloudRestoreState =
                mockk<ObserveCloudRestoreStateUseCase> {
                    every { this@mockk.invoke() } returns MutableStateFlow(mockk(relaxed = true))
                },
            observeTransferProtectionStatus =
                mockk<ObserveTransferProtectionStatusUseCase> {
                    every { this@mockk.invoke() } returns MutableStateFlow(mockk(relaxed = true))
                },
            refreshTransferProtectionStatus = mockk(relaxed = true),
            syncDelegate =
                CloudAccountSyncDelegate(
                    observeSyncStatus =
                        mockk<ObserveSyncStatusUseCase> {
                            every { this@mockk.invoke() } returns syncStatusFlow
                        },
                    requestManualSync = requestManualSync,
                    isCloudServerConfigured =
                        mockk<IsCloudServerConfiguredUseCase> {
                            every { this@mockk.invoke() } answers { serverConfigured }
                        },
                ),
            lifecycleDelegate =
                CloudAccountLifecycleDelegate(
                    exportCloudData = mockk<ExportCloudDataUseCase>(relaxed = true),
                    deleteCloudAccount = mockk<DeleteCloudAccountUseCase>(relaxed = true),
                    signOutCloudAccount = signOutCloudAccount,
                    backupFileDataSource = mockk(relaxed = true),
                ),
        )

    @Test
    fun givenPreActivationDisclosure_whenDismissed_thenSendsZeroRequests() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(CloudAccountContract.UiEvent.CreateAccountClicked)
            assertThat(viewModel.uiState.value.pendingActivationAction)
                .isEqualTo(PendingActivationAction.CREATE_ANONYMOUS)
            viewModel.onEvent(CloudAccountContract.UiEvent.ActivationDismissed)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.pendingActivationAction).isNull()
            coVerify(exactly = 0) { createAccount() }

            viewModel.onEvent(CloudAccountContract.UiEvent.SignInWithGoogleClicked)
            assertThat(viewModel.uiState.value.pendingActivationAction)
                .isEqualTo(PendingActivationAction.SIGN_IN_GOOGLE)
            viewModel.onEvent(CloudAccountContract.UiEvent.ActivationDismissed)
            assertThat(viewModel.uiState.value.pendingActivationAction).isNull()
            coVerify(exactly = 0) { signInWithGoogle(any(), any(), any()) }

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.PrivacyPolicyClicked)
                assertThat(awaitItem()).isEqualTo(CloudAccountContract.UiEffect.OpenPrivacyPolicy)
            }
        }

    @Test
    fun givenActiveAccount_whenSyncNowClicked_thenDelegatesOnlyWhenEligible() =
        runTest {
            accountFlow.value = sampleAccount
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(CloudAccountContract.UiEvent.SyncNowClicked)
            advanceUntilIdle()
            coVerify(exactly = 1) { requestManualSync() }

            syncStatusFlow.value = SyncStatusSnapshot(status = SyncStatus.SYNCING)
            advanceUntilIdle()
            viewModel.onEvent(CloudAccountContract.UiEvent.SyncNowClicked)
            advanceUntilIdle()
            coVerify(exactly = 1) { requestManualSync() }

            serverConfigured = false
            syncStatusFlow.value = SyncStatusSnapshot(status = SyncStatus.IDLE)
            val unconfiguredVm = createViewModel()
            advanceUntilIdle()
            assertThat(unconfiguredVm.uiState.value.isServerConfigured).isFalse()
            unconfiguredVm.onEvent(CloudAccountContract.UiEvent.SyncNowClicked)
            advanceUntilIdle()
            coVerify(exactly = 1) { requestManualSync() }
        }

    @Test
    fun givenActiveAccount_whenSignOutDismissedThenConfirmed_thenClearsSessionAfterConfirm() =
        runTest {
            accountFlow.value = sampleAccount
            coEvery { signOutCloudAccount() } coAnswers { accountFlow.value = null }
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(CloudAccountContract.UiEvent.SignOutClicked)
            assertThat(viewModel.uiState.value.showSignOutConfirmDialog).isTrue()
            viewModel.onEvent(CloudAccountContract.UiEvent.SignOutDismissed)
            assertThat(viewModel.uiState.value.showSignOutConfirmDialog).isFalse()
            coVerify(exactly = 0) { signOutCloudAccount() }

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.SignOutClicked)
                viewModel.onEvent(CloudAccountContract.UiEvent.SignOutConfirmed)
                advanceUntilIdle()

                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_sign_out_success),
                )
            }
            assertThat(viewModel.uiState.value.account).isNull()
            assertThat(viewModel.uiState.value.showSignOutConfirmDialog).isFalse()
            assertThat(viewModel.uiState.value.isSigningOut).isFalse()
            coVerify(exactly = 1) { signOutCloudAccount() }
        }

    @Test
    fun givenManualSyncInFlight_whenDoubleTapped_thenInvokesSyncOnlyOnce() =
        runTest {
            val gate = CompletableDeferred<SyncRunResult>()
            coEvery { requestManualSync() } coAnswers { gate.await() }
            accountFlow.value = sampleAccount
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(CloudAccountContract.UiEvent.SyncNowClicked)
            viewModel.onEvent(CloudAccountContract.UiEvent.SyncNowClicked)
            gate.complete(SyncRunResult.Success)
            advanceUntilIdle()

            coVerify(exactly = 1) { requestManualSync() }
        }

    @Test
    fun givenManualSyncReturnsUnauthorized_whenSynced_thenSurfacesSessionExpired() =
        runTest {
            coEvery { requestManualSync() } coAnswers {
                // Simulate CloudAccountRepositoryImpl clearing credentials on 401 refresh rejection
                // before syncNow returns UNAUTHORIZED.
                accountFlow.value = null
                SyncRunResult.PermanentFailure(SyncFailureInfo(SyncFailureKind.AUTH, "UNAUTHORIZED"))
            }
            accountFlow.value = sampleAccount
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(CloudAccountContract.UiEvent.SyncNowClicked)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.account).isNull()
            assertThat(viewModel.uiState.value.isSessionExpired).isTrue()
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_session_expired)
        }

    @Test
    fun givenSignedInAccount_whenOptInEventsReceived_thenIgnoresThem() =
        runTest {
            accountFlow.value = sampleAccount
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(CloudAccountContract.UiEvent.CreateAccountClicked)
            viewModel.onEvent(CloudAccountContract.UiEvent.SignInWithGoogleClicked)

            assertThat(viewModel.uiState.value.pendingActivationAction).isNull()
        }
}
