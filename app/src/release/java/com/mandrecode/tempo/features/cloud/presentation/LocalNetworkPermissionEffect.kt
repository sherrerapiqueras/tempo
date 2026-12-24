package com.mandrecode.tempo.features.cloud.presentation

import androidx.compose.runtime.Composable

/**
 * Release no-op: production builds talk exclusively to public HTTPS endpoints and never declare
 * `ACCESS_LOCAL_NETWORK`.
 */
@Composable
internal fun LocalNetworkPermissionEffect() = Unit
