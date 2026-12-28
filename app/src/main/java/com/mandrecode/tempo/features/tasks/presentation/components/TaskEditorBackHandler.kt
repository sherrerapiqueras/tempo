package com.mandrecode.tempo.features.tasks.presentation.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mandrecode.tempo.core.ui.editor.EDITOR_INTERCEPTS_LEGACY_IME_BACK
import com.mandrecode.tempo.core.ui.editor.EditorBackHandler
import com.mandrecode.tempo.core.ui.editor.EditorField
import com.mandrecode.tempo.core.ui.editor.EditorFocusState
import com.mandrecode.tempo.core.ui.editor.editorDescriptionFocus
import com.mandrecode.tempo.core.ui.editor.editorTitleFocus

internal typealias TaskEditorField = EditorField

internal typealias TaskEditorFocusState = EditorFocusState

@Composable
internal fun TaskEditorBackHandler(
    focusState: TaskEditorFocusState,
    isKeyboardVisible: Boolean? = null,
) {
    if (isKeyboardVisible != null) {
        EditorBackHandler(focusState = focusState, isKeyboardVisible = isKeyboardVisible)
    } else {
        EditorBackHandler(focusState = focusState)
    }
}

internal val TASK_EDITOR_INTERCEPTS_LEGACY_IME_BACK = EDITOR_INTERCEPTS_LEGACY_IME_BACK

internal fun Modifier.taskTitleFocus(focusConfig: TaskBottomSheetFocusConfig): Modifier =
    editorTitleFocus(
        titleFocusRequester = focusConfig.titleFocusRequester,
        focusState = focusConfig.focusState,
        clearEditorFocus = focusConfig.clearEditorFocus,
        interceptsLegacyImeBack = focusConfig.interceptsLegacyImeBack,
    )

internal fun Modifier.taskDescriptionFocus(focusConfig: TaskBottomSheetFocusConfig): Modifier =
    editorDescriptionFocus(
        focusState = focusConfig.focusState,
        clearEditorFocus = focusConfig.clearEditorFocus,
        interceptsLegacyImeBack = focusConfig.interceptsLegacyImeBack,
    )
