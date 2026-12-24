package com.mandrecode.tempo.features.cloud.domain.repository

import com.mandrecode.tempo.features.cloud.domain.model.GoogleSignInResult

/**
 * Pure-Kotlin port for requesting external OIDC ID tokens from the platform credential manager (#292).
 */
interface IdentitySignInGateway {
    /** Returns `true` when Google Sign-In is configured in this build. */
    fun isGoogleSignInConfigured(): Boolean

    /** Prompts the user for a Google ID token without logging or persisting the raw token. */
    suspend fun requestGoogleIdToken(): GoogleSignInResult
}
