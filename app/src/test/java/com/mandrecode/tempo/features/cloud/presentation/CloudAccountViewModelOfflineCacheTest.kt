package com.mandrecode.tempo.features.cloud.presentation

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.cloud.domain.model.CachedCloudAccountMetadata
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.usecase.DeleteCloudAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ExportCloudDataUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.IsCloudServerConfiguredUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ListCloudDevicesUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudAccountMetadataUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudRestoreStateUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveTransferProtectionStatusUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.SignOutCloudAccountUseCase
import com.mandrecode.tempo.features.sync.domain.model.SyncStatusSnapshot
import com.mandrecode.tempo.features.sync.domain.usecase.ObserveSyncStatusUseCase
import io.mockk.coEvery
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
class CloudAccountViewModelOfflineCacheTest {
    private val testDispatcher = StandardTestDispatcher()
    private val sampleAccount = CloudAccount(accountId = "acc-1", deviceId = "dev-1")
    private val sampleTime = Instant.parse("2026-12-30T10:00:00Z")
    private val dev1 = CloudDevice(id = "dev-1", createdAt = sampleTime, lastSeenAt = sampleTime, isCurrent = true)

    private lateinit var accountFlow: MutableStateFlow<CloudAccount?>
    private lateinit var metadataFlow: MutableStateFlow<CachedCloudAccountMetadata?>
    private lateinit var listDevices: ListCloudDevicesUseCase

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        accountFlow = MutableStateFlow(sampleAccount)
        metadataFlow =
            MutableStateFlow(
                CachedCloudAccountMetadata(
                    accountId = "acc-1",
                    devices = listOf(dev1),
                    linkedProviders = listOf(IdentityProvider.GOOGLE),
                    devicesUpdatedAt = sampleTime,
                    summaryUpdatedAt = sampleTime,
                ),
            )
        listDevices = mockk()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): CloudAccountViewModel =
        CloudAccountViewModel(
            observeCloudAccount =
                mockk<ObserveCloudAccountUseCase> { every { this@mockk.invoke() } returns accountFlow },
            observeCloudAccountMetadata =
                mockk<ObserveCloudAccountMetadataUseCase> { every { this@mockk.invoke() } returns metadataFlow },
            createAnonymousAccount = mockk(relaxed = true),
            getCloudAccountSummary =
                mockk {
                    coEvery { this@mockk.invoke() } returns CloudResult.Failure(CloudError.NetworkError)
                },
            linkGoogleAccount = mockk(relaxed = true),
            signInWithGoogle = mockk(relaxed = true),
            listCloudDevices = listDevices,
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
                            every { this@mockk.invoke() } returns MutableStateFlow(SyncStatusSnapshot())
                        },
                    requestManualSync = mockk(relaxed = true),
                    isCloudServerConfigured =
                        mockk<IsCloudServerConfiguredUseCase> { every { this@mockk.invoke() } returns true },
                ),
            lifecycleDelegate =
                CloudAccountLifecycleDelegate(
                    exportCloudData = mockk<ExportCloudDataUseCase>(relaxed = true),
                    deleteCloudAccount = mockk<DeleteCloudAccountUseCase>(relaxed = true),
                    signOutCloudAccount = mockk<SignOutCloudAccountUseCase>(relaxed = true),
                    backupFileDataSource = mockk(relaxed = true),
                ),
        )

    @Test
    fun givenOfflineRefreshWithCachedMetadata_whenStarted_thenKeepsCachedDevicesAndGoogleStatus() =
        runTest {
            coEvery { listDevices() } returns CloudResult.Failure(CloudError.NetworkError)
            val viewModel = createViewModel()

            assertThat(viewModel.uiState.value.devices).containsExactly(dev1)
            assertThat(viewModel.uiState.value.isGoogleLinked).isTrue()
            assertThat(viewModel.uiState.value.devicesUpdatedAt).isEqualTo(sampleTime)

            advanceUntilIdle()

            assertThat(viewModel.uiState.value.devices).containsExactly(dev1)
            assertThat(viewModel.uiState.value.isGoogleLinked).isTrue()
            assertThat(viewModel.uiState.value.isDevicesRefreshOffline).isTrue()
        }

    @Test
    fun givenOfflineBannerShown_whenRefreshSucceeds_thenClearsOfflineBanner() =
        runTest {
            coEvery { listDevices() } returnsMany
                listOf(
                    CloudResult.Failure(CloudError.NetworkError),
                    CloudResult.Success(listOf(dev1)),
                )
            val viewModel = createViewModel()
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.isDevicesRefreshOffline).isTrue()

            viewModel.onEvent(CloudAccountContract.UiEvent.RefreshDevicesClicked)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.isDevicesRefreshOffline).isFalse()
            assertThat(viewModel.uiState.value.devices).containsExactly(dev1)
        }

    @Test
    fun givenCachedDevices_whenSessionRevoked_thenClearsDevicesAndOfflineBanner() =
        runTest {
            coEvery { listDevices() } returns CloudResult.Failure(CloudError.SessionRevoked)
            val viewModel = createViewModel()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.devices).isEmpty()
            assertThat(viewModel.uiState.value.isGoogleLinked).isFalse()
            assertThat(viewModel.uiState.value.devicesUpdatedAt).isNull()
            assertThat(viewModel.uiState.value.isDevicesRefreshOffline).isFalse()
        }

    @Test
    fun givenNullAccountThenAccountWithCachedMetadata_whenObserved_thenHydratesImmediately() =
        runTest {
            accountFlow.value = null
            coEvery { listDevices() } returns CloudResult.Failure(CloudError.NetworkError)
            val viewModel = createViewModel()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.devices).isEmpty()
            assertThat(viewModel.uiState.value.isGoogleLinked).isFalse()
            assertThat(viewModel.uiState.value.devicesUpdatedAt).isNull()

            accountFlow.value = sampleAccount
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.devices).containsExactly(dev1)
            assertThat(viewModel.uiState.value.isGoogleLinked).isTrue()
            assertThat(viewModel.uiState.value.devicesUpdatedAt).isEqualTo(sampleTime)
            assertThat(viewModel.uiState.value.isDevicesRefreshOffline).isFalse()
        }
}
