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
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.io.encoding.Base64
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential as PlayGoogleIdTokenCredential

/**
 * Android Credential Manager + Google ID implementation of [IdentitySignInGateway] (#292).
 *
 * Generates a fresh 32-byte CSPRNG nonce per attempt, passes its lowercase SHA-256 hex digest to
 * Credential Manager, and returns the raw nonce alongside the ID token for backend verification.
 * Requires an Activity [context] so the platform credential selector sheet can attach cleanly.
 * Never logs raw ID tokens, nonces, or personal profile data.
 */
class CredentialManagerGoogleSignInGateway internal constructor(
    private val context: Context,
    private val webClientId: String,
    private val credentialManager: CredentialManager,
    private val nonceGenerator: () -> String,
    private val optionBuilder: (serverClientId: String, hashedNonce: String) -> GetGoogleIdOption,
    private val credentialParser: (CustomCredential) -> GoogleIdTokenParts?,
) : IdentitySignInGateway {
    constructor(
        context: Context,
        webClientId: String,
        credentialManager: CredentialManager = CredentialManager.create(context),
    ) : this(
        context = context,
        webClientId = webClientId,
        credentialManager = credentialManager,
        nonceGenerator = ::generateRawNonce,
        optionBuilder = ::buildGoogleIdOption,
        credentialParser = ::parsePlayGoogleCredential,
    )

    override fun isGoogleSignInConfigured(): Boolean = webClientId.isNotBlank()

    override suspend fun requestGoogleIdToken(): GoogleSignInResult {
        val normalizedClientId = webClientId.trim()
        if (normalizedClientId.isEmpty()) {
            return GoogleSignInResult.NotConfigured
        }
        val rawNonce = nonceGenerator()
        val hashedNonce = sha256Hex(rawNonce)
        val option = optionBuilder(normalizedClientId, hashedNonce)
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
                val parsed = credentialParser(credential)
                val idToken = parsed?.idToken?.trim().orEmpty()
                if (idToken.isEmpty()) {
                    GoogleSignInResult.Failed
                } else {
                    GoogleSignInResult.Success(
                        GoogleIdTokenCredential(
                            idToken = idToken,
                            displayLabel = parsed?.displayLabel,
                            rawNonce = rawNonce,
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

internal data class GoogleIdTokenParts(
    val idToken: String,
    val displayLabel: String?,
) {
    override fun toString(): String =
        "GoogleIdTokenParts(idToken=[REDACTED], " +
            "hasDisplayLabel=${!displayLabel.isNullOrBlank()})"
}

private const val NONCE_BYTE_LENGTH = 32
private const val HEX_DIGITS = "0123456789abcdef"
private const val HIGH_NIBBLE_SHIFT = 4
private const val NIBBLE_MASK = 0x0F
private val UNPADDED_BASE64_URL = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
private val SHARED_SECURE_RANDOM = SecureRandom()

internal fun generateRawNonce(random: SecureRandom = SHARED_SECURE_RANDOM): String {
    val bytes = ByteArray(NONCE_BYTE_LENGTH)
    random.nextBytes(bytes)
    return UNPADDED_BASE64_URL.encode(bytes)
}

internal fun sha256Hex(value: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray())
    val chars = CharArray(digest.size * 2)
    digest.forEachIndexed { index, byte ->
        val unsigned = byte.toInt()
        chars[index * 2] = HEX_DIGITS[(unsigned ushr HIGH_NIBBLE_SHIFT) and NIBBLE_MASK]
        chars[index * 2 + 1] = HEX_DIGITS[unsigned and NIBBLE_MASK]
    }
    return String(chars)
}

private fun buildGoogleIdOption(
    serverClientId: String,
    hashedNonce: String,
): GetGoogleIdOption =
    GetGoogleIdOption
        .Builder()
        .setServerClientId(serverClientId)
        .setNonce(hashedNonce)
        .setFilterByAuthorizedAccounts(false)
        .setAutoSelectEnabled(false)
        .build()

private fun parsePlayGoogleCredential(credential: CustomCredential): GoogleIdTokenParts {
    val googleCredential = PlayGoogleIdTokenCredential.createFrom(credential.data)
    val localLabel =
        googleCredential.displayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: googleCredential.id.trim().takeIf { it.isNotEmpty() }
    return GoogleIdTokenParts(
        idToken = googleCredential.idToken,
        displayLabel = localLabel,
    )
}
