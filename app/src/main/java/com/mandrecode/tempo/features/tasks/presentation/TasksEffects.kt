package com.mandrecode.tempo.features.tasks.presentation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.components.TempoSnackbarVisuals

/**
 * Shows one [TasksViewModel] effect on [snackbarHostState] and reports the undo outcome back.
 *
 * Shared by Tasks and by Focus, which hosts its own Tasks view model for the task editor: a save
 * that fails after the form has closed still has to say so wherever the user is (#434).
 */
internal suspend fun showTasksEffect(
    effect: TasksContract.UiEffect,
    context: Context,
    snackbarHostState: SnackbarHostState,
    onEvent: (TasksContract.UiEvent) -> Unit,
) {
    when (effect) {
        is TasksContract.UiEffect.ShowSnackbar -> {
            val actionLabel = effect.actionResId?.let(context::getString)
            val result =
                snackbarHostState.showSnackbar(
                    visuals =
                        TempoSnackbarVisuals(
                            annotatedMessage = effect.toAnnotatedMessage(context),
                            actionLabel = actionLabel,
                            duration =
                                if (actionLabel == null) {
                                    SnackbarDuration.Short
                                } else {
                                    SnackbarDuration.Long
                                },
                        ),
                )
            effect.deletionToken?.let { token ->
                onEvent(
                    if (result == SnackbarResult.ActionPerformed) {
                        TasksContract.UiEvent.UndoDeletion(token)
                    } else {
                        TasksContract.UiEvent.DismissDeletionUndo(token)
                    },
                )
            }
        }

        is TasksContract.UiEffect.ShareTask -> {
            context.shareTaskText(subject = effect.subject, text = effect.text)
        }
    }
}

internal fun buildShareTaskIntent(
    subject: String,
    text: String,
    intentFactory: (String) -> Intent = ::Intent,
): Intent =
    intentFactory(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }

@Suppress("LocalContextGetResourceValueCall")
internal fun Context.shareTaskText(
    subject: String,
    text: String,
    intentFactory: (String) -> Intent = ::Intent,
    chooserFactory: (Intent, CharSequence) -> Intent = Intent::createChooser,
): Boolean =
    try {
        val sendIntent = buildShareTaskIntent(subject, text, intentFactory)
        val chooser = chooserFactory(sendIntent, getString(R.string.share_task))
        startActivity(chooser)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

@Suppress("LocalContextGetResourceValueCall")
private fun TasksContract.UiEffect.ShowSnackbar.toAnnotatedMessage(context: Context): AnnotatedString {
    val segment = boldSegment
    if (segment != null) {
        return buildAnnotatedString {
            append(context.getString(segment.prefixResId).trimEnd())
            append(" ")
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                append(segment.word)
            }
            append(context.getString(segment.suffixResId))
        }
    }
    val message =
        if (formatArgs.isNotEmpty()) {
            context.getString(requireNotNull(messageResId), *formatArgs.toTypedArray())
        } else {
            context.getString(requireNotNull(messageResId))
        }
    return AnnotatedString(message)
}
