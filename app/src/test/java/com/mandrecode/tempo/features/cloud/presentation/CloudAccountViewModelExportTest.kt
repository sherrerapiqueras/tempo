package com.mandrecode.tempo.features.cloud.presentation

import android.net.Uri
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccountSummary
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.usecase.DeleteCloudAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ExportCloudDataUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.IsCloudServerConfiguredUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudAccountMetadataUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudRestoreStateUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveTransferProtectionStatusUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.SignOutCloudAccountUseCase
import com.mandrecode.tempo.features.sync.domain.model.SyncStatusSnapshot
import com.mandrecode.tempo.features.sync.domain.usecase.ObserveSyncStatusUseCase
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
class CloudAccountViewModelExportTest {
    private val testDispatcher = StandardTestDispatcher()
    private val sampleAccount = CloudAccount(accountId = "acc-1", deviceId = "dev-1")
    private val sampleTime = Instant.parse("2026-12-22T20:00:00Z")
    private val currentDevice =
        CloudDevice(id = "dev-1", createdAt = sampleTime, lastSeenAt = sampleTime, isCurrent = true)

    private lateinit var accountFlow: MutableStateFlow<CloudAccount?>
    private lateinit var exportCloudData: ExportCloudDataUseCase
    private lateinit var backupFileDataSource: BackupFileDataSource

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        accountFlow = MutableStateFlow(sampleAccount)
        exportCloudData = mockk(relaxed = true)
        backupFileDataSource = mockk(relaxed = true)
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
            createAnonymousAccount = mockk(relaxed = true),
            getCloudAccountSummary =
                mockk {
                    coEvery { this@mockk.invoke() } returns
                        CloudResult.Success(CloudAccountSummary("acc-1", sampleTime, emptyList(), 1))
                },
            linkGoogleAccount = mockk(relaxed = true),
            signInWithGoogle = mockk(relaxed = true),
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
                            every { this@mockk.invoke() } returns MutableStateFlow(SyncStatusSnapshot())
                        },
                    requestManualSync = mockk(relaxed = true),
                    isCloudServerConfigured =
                        mockk<IsCloudServerConfiguredUseCase> {
                            every { this@mockk.invoke() } returns true
                        },
                ),
            lifecycleDelegate =
                CloudAccountLifecycleDelegate(
                    exportCloudData = exportCloudData,
                    deleteCloudAccount = mockk<DeleteCloudAccountUseCase>(relaxed = true),
                    signOutCloudAccount = mockk<SignOutCloudAccountUseCase>(relaxed = true),
                    backupFileDataSource = backupFileDataSource,
                ),
        )

    @Test
    fun givenActiveAccount_whenExportingCloudDataCancelledOrWriteFails_thenClearsPendingExportJson() =
        runTest {
            val rawJson = """{"exportVersion":1}"""
            val uri = mockk<Uri>()
            coEvery { exportCloudData() } returns CloudResult.Success(rawJson)
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.ExportCloudDataClicked)
                advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.LaunchCloudExportPicker("tempo-cloud-account-export.json"),
                )
            }
            viewModel.onEvent(CloudAccountContract.UiEvent.ExportCancelled)
            viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_error_export_write)
            coVerify(exactly = 0) { backupFileDataSource.write(any(), any()) }

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.ExportCloudDataClicked)
                advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.LaunchCloudExportPicker("tempo-cloud-account-export.json"),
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
            val rawJson = """{"exportVersion":1}"""
            val uri = mockk<Uri>()
            coEvery { exportCloudData() } returns CloudResult.Success(rawJson)
            coEvery { backupFileDataSource.write(uri, rawJson) } returns Unit
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.ExportCloudDataClicked)
                advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.LaunchCloudExportPicker("tempo-cloud-account-export.json"),
                )
                viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
                advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_export_success),
                )
            }
            assertThat(viewModel.uiState.value.isBusy).isFalse()
            assertThat(viewModel.uiState.value.isExportingData).isFalse()
            viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_error_export_write)
            coVerify(exactly = 1) { backupFileDataSource.write(uri, rawJson) }

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.ExportCloudDataClicked)
                advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.LaunchCloudExportPicker("tempo-cloud-account-export.json"),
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
            val rawJson = """{"exportVersion":1}"""
            val uri = mockk<Uri>()
            coEvery { exportCloudData() } returns CloudResult.Success(rawJson)
            coEvery { backupFileDataSource.write(uri, rawJson) } throws CancellationException("picker write cancelled")
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudAccountContract.UiEvent.ExportCloudDataClicked)
                advanceUntilIdle()
                assertThat(awaitItem()).isEqualTo(
                    CloudAccountContract.UiEffect.LaunchCloudExportPicker("tempo-cloud-account-export.json"),
                )
            }

            viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.isBusy).isFalse()
            assertThat(viewModel.uiState.value.isExportingData).isFalse()
            coEvery { backupFileDataSource.write(uri, rawJson) } returns Unit
            viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.errorMessageRes).isEqualTo(R.string.cloud_account_error_export_write)
            coVerify(exactly = 1) { backupFileDataSource.write(uri, rawJson) }
        }

    @Test
    fun givenAccountClearedMidExportFetch_whenExportReturns_thenDoesNotRetainPendingExportJson() =
        runTest {
            val rawJson = """{"exportVersion":1}"""
            val uri = mockk<Uri>()
            val exportGate = CompletableDeferred<CloudResult<String>>()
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
}
