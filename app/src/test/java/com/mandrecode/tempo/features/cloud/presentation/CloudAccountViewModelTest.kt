package com.mandrecode.tempo.features.cloud.presentation

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.usecase.CreateAnonymousAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ListCloudDevicesUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.RevokeCloudDeviceUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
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
    private lateinit var observeAccount: ObserveCloudAccountUseCase
    private lateinit var createAccount: CreateAnonymousAccountUseCase
    private lateinit var listDevices: ListCloudDevicesUseCase
    private lateinit var revokeDevice: RevokeCloudDeviceUseCase

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        accountFlow = MutableStateFlow(null)
        observeAccount =
            mockk {
                every { this@mockk.invoke() } returns accountFlow
            }
        createAccount = mockk(relaxed = true)
        listDevices = mockk(relaxed = true)
        revokeDevice = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): CloudAccountViewModel =
        CloudAccountViewModel(
            observeCloudAccount = observeAccount,
            createAnonymousAccount = createAccount,
            listCloudDevices = listDevices,
            revokeCloudDevice = revokeDevice,
        )

    @Test
    fun givenNoAccount_whenInitialized_thenDoesNotLoadDevices() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.account).isNull()
            assertThat(viewModel.uiState.value.devices).isEmpty()
            coVerify(exactly = 0) { listDevices() }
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
}
