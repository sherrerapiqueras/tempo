package com.mandrecode.tempo.infrastructure.cloud

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.mandrecode.tempo.features.cloud.domain.model.GoogleIdTokenCredential
import com.mandrecode.tempo.features.cloud.domain.model.GoogleSignInResult
import com.mandrecode.tempo.features.cloud.domain.repository.IdentitySignInGateway
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential as PlayGoogleIdTokenCredential

/**
 * Android Credential Manager + Google ID implementation of [IdentitySignInGateway] (#292).
 *
 * Requires an Activity [context] so the platform credential selector sheet can attach cleanly.
 * Never logs raw ID tokens or personal profile data.
 */
class CredentialManagerGoogleSignInGateway(
    private val context: Context,
    private val webClientId: String,
    private val credentialManager: CredentialManager = CredentialManager.create(context),
) : IdentitySignInGateway {
    override fun isGoogleSignInConfigured(): Boolean = webClientId.isNotBlank()

    override suspend fun requestGoogleIdToken(): GoogleSignInResult {
        val normalizedClientId = webClientId.trim()
        if (normalizedClientId.isEmpty()) {
            return GoogleSignInResult.NotConfigured
        }
        val option =
            GetGoogleIdOption
                .Builder()
                .setServerClientId(normalizedClientId)
                .setFilterByAuthorizedAccounts(false)
                .setAutoSelectEnabled(false)
                .build()
        val request =
            GetCredentialRequest
                .Builder()
                .addCredentialOption(option)
                .build()

        return try {
            val response = credentialManager.getCredential(context = context, request = request)
            val credential = response.credential
            if (credential is CustomCredential &&
                credential.type == PlayGoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleCredential = PlayGoogleIdTokenCredential.createFrom(credential.data)
                val idToken = googleCredential.idToken.trim()
                if (idToken.isEmpty()) {
                    GoogleSignInResult.Failed
                } else {
                    val localLabel =
                        googleCredential.displayName?.trim()?.takeIf { it.isNotEmpty() }
                            ?: googleCredential.id.trim().takeIf { it.isNotEmpty() }
                    GoogleSignInResult.Success(
                        GoogleIdTokenCredential(
                            idToken = idToken,
                            displayLabel = localLabel,
                        ),
                    )
                }
            } else {
                GoogleSignInResult.Failed
            }
        } catch (_: GetCredentialCancellationException) {
            GoogleSignInResult.Cancelled
        } catch (_: NoCredentialException) {
            GoogleSignInResult.NoCredential
        } catch (_: GoogleIdTokenParsingException) {
            GoogleSignInResult.Failed
        } catch (_: GetCredentialException) {
            GoogleSignInResult.Failed
        }
    }
}
