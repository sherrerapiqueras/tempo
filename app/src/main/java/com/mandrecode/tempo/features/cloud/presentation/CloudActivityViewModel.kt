package com.mandrecode.tempo.features.cloud.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mandrecode.tempo.features.cloud.domain.model.CloudLogSanitizer
import com.mandrecode.tempo.features.cloud.domain.usecase.ClearCloudActivityUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudActivityUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** MVI ViewModel backing Connection activity and sanitized Raw log screens (#697). */
@HiltViewModel
class CloudActivityViewModel
    @Inject
    constructor(
        observeCloudActivity: ObserveCloudActivityUseCase,
        private val clearCloudActivity: ClearCloudActivityUseCase,
    ) : ViewModel() {
        private val _uiState =
            MutableStateFlow(
                CloudActivityContract.UiState(snapshot = observeCloudActivity().value),
            )
        val uiState: StateFlow<CloudActivityContract.UiState> = _uiState.asStateFlow()

        private val _uiEffect = Channel<CloudActivityContract.UiEffect>(Channel.BUFFERED)
        val uiEffect = _uiEffect.receiveAsFlow()

        init {
            viewModelScope.launch {
                observeCloudActivity().collect { snapshot ->
                    _uiState.update { state ->
                        val keepExpanded =
                            state.expandedEntryId?.takeIf { id ->
                                snapshot.networkEntries.any { it.id == id }
                            }
                        state.copy(snapshot = snapshot, expandedEntryId = keepExpanded)
                    }
                }
            }
        }

        fun onEvent(event: CloudActivityContract.UiEvent) {
            when (event) {
                is CloudActivityContract.UiEvent.EntryClicked -> {
                    _uiState.update { state ->
                        state.copy(
                            expandedEntryId = if (state.expandedEntryId == event.entryId) null else event.entryId,
                        )
                    }
                }

                CloudActivityContract.UiEvent.CopyRawLogClicked -> {
                    val exported = CloudLogSanitizer.formatRawLogExport(_uiState.value.snapshot)
                    if (exported.isNotEmpty()) {
                        _uiEffect.trySend(CloudActivityContract.UiEffect.CopyToClipboard(exported))
                    }
                }

                CloudActivityContract.UiEvent.ClearClicked -> {
                    _uiState.update { it.copy(showClearConfirmDialog = true) }
                }

                CloudActivityContract.UiEvent.ClearConfirmed -> {
                    clearCloudActivity()
                    _uiState.update {
                        it.copy(showClearConfirmDialog = false, expandedEntryId = null)
                    }
                    _uiEffect.trySend(CloudActivityContract.UiEffect.LogCleared)
                }

                CloudActivityContract.UiEvent.ClearDismissed -> {
                    _uiState.update { it.copy(showClearConfirmDialog = false) }
                }
            }
        }
    }
