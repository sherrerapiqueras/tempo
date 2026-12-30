package com.mandrecode.tempo.features.cloud.presentation

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import com.mandrecode.tempo.R
import kotlin.time.Instant

private const val SHORT_ID_LENGTH = 8

@Composable
internal fun CloudErrorSnackbarEffect(
    errorMessageRes: Int?,
    snackbarHostState: SnackbarHostState,
    onDismiss: () -> Unit,
) {
    val message = errorMessageRes?.let { stringResource(it) }
    val dismissLabel = stringResource(R.string.cloud_account_dismiss)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(errorMessageRes, message) {
        if (message != null) {
            snackbarHostState.showSnackbar(
                message = message,
                actionLabel = dismissLabel,
                duration = SnackbarDuration.Short,
            )
            currentOnDismiss()
        }
    }
}

internal fun copyTextToClipboard(
    context: Context,
    label: String,
    value: String,
    copiedToastMessage: String,
    showLegacyToast: Boolean = true,
) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
    if (showLegacyToast && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, copiedToastMessage, Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun formatLastSeen(instant: Instant): String {
    val millis = instant.toEpochMilliseconds()
    val now = System.currentTimeMillis()
    val locale = LocalLocale.current.platformLocale
    return if (now - millis < DateUtils.MINUTE_IN_MILLIS) {
        stringResource(R.string.cloud_account_just_now)
    } else {
        DateUtils
            .getRelativeTimeSpanString(millis, now, DateUtils.MINUTE_IN_MILLIS)
            .toString()
            .replaceFirstChar { it.lowercase(locale) }
    }
}

internal fun String.shortenedId(): String = if (length > SHORT_ID_LENGTH) take(SHORT_ID_LENGTH) else this
