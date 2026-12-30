package com.mandrecode.tempo.features.cloud.presentation

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.cloud.domain.model.CloudActivityDirection
import com.mandrecode.tempo.features.cloud.domain.model.CloudActivitySnapshot
import com.mandrecode.tempo.features.cloud.domain.model.CloudNetworkActivityEntry
import com.mandrecode.tempo.features.cloud.domain.model.CloudOperationType
import com.mandrecode.tempo.features.cloud.domain.model.CloudRequestOutcome
import com.mandrecode.tempo.features.cloud.domain.usecase.ClearCloudActivityUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudActivityUseCase
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.collections.immutable.persistentListOf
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
class CloudActivityViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val sampleEntry =
        CloudNetworkActivityEntry(
            id = "e1",
            timestamp = Instant.parse("2026-12-30T10:00:00Z"),
            operation = CloudOperationType.SYNC_PULL,
            direction = CloudActivityDirection.INBOUND,
            method = "GET",
            sanitizedPath = "/v1/sync/pull",
            statusCode = 200,
            outcome = CloudRequestOutcome.SUCCESS,
            durationMs = 55,
            requestBytes = null,
            responseBytes = 256,
            correlationId = "cid-1",
            errorSummary = null,
        )

    private lateinit var flow: MutableStateFlow<CloudActivitySnapshot>
    private lateinit var clearUseCase: ClearCloudActivityUseCase

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        flow = MutableStateFlow(CloudActivitySnapshot(networkEntries = persistentListOf(sampleEntry)))
        clearUseCase = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): CloudActivityViewModel =
        CloudActivityViewModel(
            observeCloudActivity =
                mockk<ObserveCloudActivityUseCase> {
                    every { this@mockk.invoke() } returns flow
                },
            clearCloudActivity = clearUseCase,
        )

    @Test
    fun givenEntry_whenClickedTwice_thenTogglesExpandedState() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(CloudActivityContract.UiEvent.EntryClicked("e1"))
            assertThat(viewModel.uiState.value.expandedEntryId).isEqualTo("e1")

            viewModel.onEvent(CloudActivityContract.UiEvent.EntryClicked("e1"))
            assertThat(viewModel.uiState.value.expandedEntryId).isNull()
        }

    @Test
    fun givenSnapshot_whenCopyClicked_thenEmitsCopyEffect() =
        runTest {
            val viewModel = createViewModel()
            viewModel.uiEffect.test {
                viewModel.onEvent(CloudActivityContract.UiEvent.CopyRawLogClicked)
                val effect = awaitItem() as CloudActivityContract.UiEffect.CopyToClipboard
                assertThat(effect.text).contains("[HTTP] GET /v1/sync/pull -> 200 (55ms)")
            }
        }

    @Test
    fun givenClearDialog_whenConfirmed_thenClearsAndEmitsLogCleared() =
        runTest {
            val viewModel = createViewModel()
            viewModel.onEvent(CloudActivityContract.UiEvent.ClearClicked)
            assertThat(viewModel.uiState.value.showClearConfirmDialog).isTrue()

            viewModel.uiEffect.test {
                viewModel.onEvent(CloudActivityContract.UiEvent.ClearConfirmed)
                assertThat(awaitItem()).isEqualTo(CloudActivityContract.UiEffect.LogCleared)
            }
            verify(exactly = 1) { clearUseCase() }
            assertThat(viewModel.uiState.value.showClearConfirmDialog).isFalse()
        }
}
