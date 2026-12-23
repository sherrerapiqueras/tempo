package com.mandrecode.tempo.features.settings.presentation

import android.content.Context
import android.content.Intent
import android.os.Process
import android.widget.Toast
import androidx.core.net.toUri
import com.mandrecode.tempo.MainActivity
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.settings.presentation.SettingsContract.UiEffect

internal fun handleSettingsEffect(
    effect: UiEffect,
    context: Context,
    driveConsent: DriveConsentLaunchers,
    requestNotificationPermission: () -> Unit,
    launchExport: (String) -> Unit,
    launchImport: () -> Unit,
    showReplacingToast: (String) -> Unit,
) {
    when (effect) {
        is UiEffect.LaunchDriveConsent -> {
            driveConsent.forBackup(effect.intent)
        }

        is UiEffect.LaunchDriveRestoreConsent -> {
            driveConsent.forRestore(effect.intent)
        }

        UiEffect.RequestNotificationPermission -> {
            requestNotificationPermission()
        }

        is UiEffect.OpenGoogleStorage -> {
            openGoogleStorage(context)
        }

        is UiEffect.LaunchExportPicker -> {
            launchExport(effect.suggestedFileName)
        }

        is UiEffect.LaunchImportPicker -> {
            launchImport()
        }

        is UiEffect.ShowMessage -> {
            showMessage(context, effect)
        }

        is UiEffect.ShowFeatureFlagsCountdown,
        UiEffect.ShowFeatureFlagsUnlocked,
        UiEffect.ShowFeatureFlagsAlreadyUnlocked,
        -> {
            showFeatureFlagsToast(context, effect, showReplacingToast)
        }

        UiEffect.RestartApp -> {
            restartApp(context)
        }
    }
}

private fun showFeatureFlagsToast(
    context: Context,
    effect: UiEffect,
    showReplacingToast: (String) -> Unit,
) {
    @Suppress("LocalContextGetResourceValueCall")
    val message =
        when (effect) {
            is UiEffect.ShowFeatureFlagsCountdown -> {
                context.resources.getQuantityString(
                    R.plurals.feature_flags_steps_remaining,
                    effect.stepsRemaining,
                    effect.stepsRemaining,
                )
            }

            UiEffect.ShowFeatureFlagsUnlocked -> {
                context.getString(R.string.feature_flags_unlocked)
            }

            UiEffect.ShowFeatureFlagsAlreadyUnlocked -> {
                context.getString(R.string.feature_flags_already_unlocked)
            }

            else -> {
                return
            }
        }
    showReplacingToast(message)
}

private fun openGoogleStorage(context: Context) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, GOOGLE_STORAGE_URL.toUri()))
    }
}

private fun showMessage(
    context: Context,
    effect: SettingsContract.UiEffect.ShowMessage,
) {
    @Suppress("LocalContextGetResourceValueCall")
    val message =
        if (effect.formatArgs.isNotEmpty()) {
            context.getString(effect.message, *effect.formatArgs.toTypedArray())
        } else {
            context.getString(effect.message)
        }
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

private fun restartApp(context: Context) {
    context.startActivity(
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
    )
    Process.killProcess(Process.myPid())
}

/** Where a Google account's storage is managed and freed. */
private const val GOOGLE_STORAGE_URL = "https://one.google.com/storage"
