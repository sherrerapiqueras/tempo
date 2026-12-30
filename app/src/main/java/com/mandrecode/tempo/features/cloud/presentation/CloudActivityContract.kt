package com.mandrecode.tempo.features.cloud.presentation

import com.mandrecode.tempo.features.cloud.domain.model.CloudActivitySnapshot

/** MVI contract for the Connection activity & sanitized Raw log screens (#697). */
object CloudActivityContract {
    data class UiState(
        val snapshot: CloudActivitySnapshot = CloudActivitySnapshot(),
        val expandedEntryId: String? = null,
        val showClearConfirmDialog: Boolean = false,
    )

    sealed interface UiEvent {
        data class EntryClicked(
            val entryId: String,
        ) : UiEvent

        data object CopyRawLogClicked : UiEvent

        data object ClearClicked : UiEvent

        data object ClearConfirmed : UiEvent

        data object ClearDismissed : UiEvent
    }

    sealed interface UiEffect {
        data class CopyToClipboard(
            val text: String,
        ) : UiEffect

        data object LogCleared : UiEffect
    }
}
