package com.mandrecode.tempo.features.cloud.presentation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.mandrecode.tempo.BuildConfig

private const val ANDROID_17_API_LEVEL = 37

/**
 * Debug-only effect that requests `ACCESS_LOCAL_NETWORK` once on Android 17+ (`targetSdk = 37`)
 * when `BuildConfig.TEMPO_API_BASE_URL` targets a local-network address such as `10.0.2.2`.
 */
@Composable
internal fun LocalNetworkPermissionEffect() {
    if (Build.VERSION.SDK_INT < ANDROID_17_API_LEVEL) return
    if (!LocalNetworkHostChecker.isLocalNetworkUrl(BuildConfig.TEMPO_API_BASE_URL)) return

    val context = LocalContext.current
    val launcher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission(),
        ) { }

    LaunchedEffect(Unit) {
        val granted =
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_LOCAL_NETWORK,
            ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            launcher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
    }
}
