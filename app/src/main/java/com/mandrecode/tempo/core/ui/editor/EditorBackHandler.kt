package com.mandrecode.tempo.core.ui.editor

import android.os.Build
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager

enum class EditorField {
    Title,
    Description,
    None,
}

/**
 * Explicit editor focus, reported by each field's `onFocusChanged`. Each field keeps its own
 * flag so a title -> description handoff never passes through a transient [EditorField.None],
 * whatever order the two focus callbacks arrive in. Keyboard visibility only gates back ownership:
 * once the keyboard has closed on its own (its hide key, or a back the keyboard consumed itself) a
 * still-focused field has nothing left to dismiss, so back goes straight to the sheet. It never
 * moves or clears focus, so a keyboard flicker during a field handoff cannot close the keyboard.
 */
@Stable
class EditorFocusState {
    private var isTitleFocused by mutableStateOf(false)
    private var isDescriptionFocused by mutableStateOf(false)
    private var isKeyboardVisible by mutableStateOf(false)

    val focusedField: EditorField
        get() =
            when {
                isDescriptionFocused -> EditorField.Description
                isTitleFocused -> EditorField.Title
                else -> EditorField.None
            }

    val ownsBack: Boolean
        get() = focusedField != EditorField.None && isKeyboardVisible

    fun onTitleFocusChanged(isFocused: Boolean) {
        isTitleFocused = isFocused
    }

    fun onDescriptionFocusChanged(isFocused: Boolean) {
        isDescriptionFocused = isFocused
    }

    fun onKeyboardVisibilityChanged(isVisible: Boolean) {
        isKeyboardVisible = isVisible
    }
}

/**
 * Claims back gestures while an editor field owns focus with the keyboard open. It must be
 * composed inside the sheet content so it registers after the sheet's own handler and therefore
 * takes priority while enabled; it stays composed and only toggles `enabled` so that ordering never
 * changes. A gesture it has started stays its own even if the keyboard closes mid-gesture. Progress
 * is consumed so the sheet does not move, cancellation leaves focus untouched, and completion clears
 * focus once to close the keyboard. Otherwise back falls through to the sheet's guarded dismissal.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorBackHandler(
    focusState: EditorFocusState,
    isKeyboardVisible: Boolean = WindowInsets.isImeVisible,
) {
    SideEffect { focusState.onKeyboardVisibilityChanged(isKeyboardVisible) }
    val focusManager = LocalFocusManager.current
    var isRoutingGesture by remember { mutableStateOf(false) }
    PredictiveBackHandler(enabled = isRoutingGesture || focusState.ownsBack) { progress ->
        isRoutingGesture = true
        try {
            progress.collect { }
            focusManager.clearFocus()
        } finally {
            isRoutingGesture = false
        }
    }
}

/**
 * Before Android 13 there is no predictive back: the keyboard consumes the first back key and hides
 * while the field keeps focus, so [EditorBackHandler] would cost an extra back press before the
 * sheet is reached. On those releases the focused field takes the back key before the keyboard and
 * clears focus itself, giving the same one-press keyboard dismissal as newer releases. Newer
 * releases are left alone so a 3-button back key is never handled twice.
 */
val EDITOR_INTERCEPTS_LEGACY_IME_BACK = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU

fun Modifier.editorTitleFocus(
    titleFocusRequester: FocusRequester,
    focusState: EditorFocusState,
    clearEditorFocus: () -> Unit,
    interceptsLegacyImeBack: Boolean = EDITOR_INTERCEPTS_LEGACY_IME_BACK,
): Modifier =
    focusRequester(titleFocusRequester)
        .onFocusChanged { focusState.onTitleFocusChanged(it.isFocused) }
        .legacyImeBack(
            focusState = focusState,
            clearEditorFocus = clearEditorFocus,
            interceptsLegacyImeBack = interceptsLegacyImeBack,
        )

fun Modifier.editorDescriptionFocus(
    focusState: EditorFocusState,
    clearEditorFocus: () -> Unit,
    interceptsLegacyImeBack: Boolean = EDITOR_INTERCEPTS_LEGACY_IME_BACK,
): Modifier =
    onFocusChanged { focusState.onDescriptionFocusChanged(it.isFocused) }
        .legacyImeBack(
            focusState = focusState,
            clearEditorFocus = clearEditorFocus,
            interceptsLegacyImeBack = interceptsLegacyImeBack,
        )

private fun Modifier.legacyImeBack(
    focusState: EditorFocusState,
    clearEditorFocus: () -> Unit,
    interceptsLegacyImeBack: Boolean,
): Modifier =
    if (interceptsLegacyImeBack) {
        onInterceptKeyBeforeSoftKeyboard { event ->
            if (event.key != Key.Back || !focusState.ownsBack) {
                return@onInterceptKeyBeforeSoftKeyboard false
            }
            if (event.type == KeyEventType.KeyUp) clearEditorFocus()
            true
        }
    } else {
        this
    }
