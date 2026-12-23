package com.mandrecode.tempo.infrastructure.cloud

import android.content.Context
import android.os.Bundle
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.cloud.domain.model.GoogleSignInResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential as PlayGoogleIdTokenCredential

class CredentialManagerGoogleSignInGatewayTest {
    private val context: Context = mockk(relaxed = true)
    private val credentialManager: CredentialManager = mockk(relaxed = true)
    private val mockOption: GetGoogleIdOption = mockk(relaxed = true)

    @Test
    fun givenSecureRandom_whenGenerateRawNonce_thenProducesDistinct43CharBase64UrlValues() {
        val first = generateRawNonce()
        val second = generateRawNonce()

        assertThat(first).matches("^[A-Za-z0-9_-]{43}$")
        assertThat(second).matches("^[A-Za-z0-9_-]{43}$")
        assertThat(first).isNotEqualTo(second)
    }

    @Test
    fun givenKnownInputs_whenSha256Hex_thenMatchesStandardLowercaseDigests() {
        assertThat(sha256Hex(""))
            .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")
        assertThat(sha256Hex("abc"))
            .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }

    @Test
    fun givenValidGoogleCredential_whenRequestGoogleIdToken_thenPassesHashedNonceAndReturnsRawNonce() =
        runTest {
            val fixedRawNonce = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG"
            val expectedHash = sha256Hex(fixedRawNonce)
            var capturedClientId: String? = null
            var capturedHashedNonce: String? = null

            val customCredential =
                mockk<CustomCredential> {
                    every { type } returns PlayGoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                    every { data } returns mockk<Bundle>(relaxed = true)
                }
            val response = mockk<GetCredentialResponse> { every { credential } returns customCredential }
            coEvery { credentialManager.getCredential(context = context, request = any()) } returns response

            val gateway =
                CredentialManagerGoogleSignInGateway(
                    context = context,
                    webClientId = " web-client-id ",
                    credentialManager = credentialManager,
                    nonceGenerator = { fixedRawNonce },
                    optionBuilder = { serverClientId, hashedNonce ->
                        capturedClientId = serverClientId
                        capturedHashedNonce = hashedNonce
                        mockOption
                    },
                    credentialParser = {
                        GoogleIdTokenParts(
                            idToken = "  google-id-token  ",
                            displayLabel = "Sergio",
                        )
                    },
                )

            val result = gateway.requestGoogleIdToken()

            assertThat(gateway.isGoogleSignInConfigured()).isTrue()
            assertThat(capturedClientId).isEqualTo("web-client-id")
            assertThat(capturedHashedNonce).isEqualTo(expectedHash)
            assertThat(result).isInstanceOf(GoogleSignInResult.Success::class.java)
            val credential = (result as GoogleSignInResult.Success).credential
            assertThat(credential.idToken).isEqualTo("google-id-token")
            assertThat(credential.displayLabel).isEqualTo("Sergio")
            assertThat(credential.rawNonce).isEqualTo(fixedRawNonce)
        }

    @Test
    fun givenBlankClientId_whenRequestGoogleIdToken_thenReturnsNotConfiguredWithoutGeneratingNonce() =
        runTest {
            var nonceGenerated = false
            val gateway =
                CredentialManagerGoogleSignInGateway(
                    context = context,
                    webClientId = "   ",
                    credentialManager = credentialManager,
                    nonceGenerator = {
                        nonceGenerated = true
                        "unused"
                    },
                    optionBuilder = { _, _ -> mockOption },
                    credentialParser = { null },
                )

            val result = gateway.requestGoogleIdToken()

            assertThat(gateway.isGoogleSignInConfigured()).isFalse()
            assertThat(result).isEqualTo(GoogleSignInResult.NotConfigured)
            assertThat(nonceGenerated).isFalse()
            coVerify(exactly = 0) { credentialManager.getCredential(any<Context>(), any<GetCredentialRequest>()) }
        }

    @Test
    fun givenInvalidOrFailedCredentialResponses_whenRequestGoogleIdToken_thenMapsToExpectedFailure() =
        runTest {
            val cases =
                listOf(
                    GetCredentialCancellationException() to GoogleSignInResult.Cancelled,
                    NoCredentialException() to GoogleSignInResult.NoCredential,
                    GoogleIdTokenParsingException(RuntimeException("parse error")) to GoogleSignInResult.Failed,
                    GetCredentialUnknownException() to GoogleSignInResult.Failed,
                )

            cases.forEach { (exception, expected) ->
                coEvery { credentialManager.getCredential(context = context, request = any()) } throws exception
                val gateway =
                    CredentialManagerGoogleSignInGateway(
                        context = context,
                        webClientId = "web-client-id",
                        credentialManager = credentialManager,
                        nonceGenerator = { generateRawNonce() },
                        optionBuilder = { _, _ -> mockOption },
                        credentialParser = { null },
                    )

                assertThat(gateway.requestGoogleIdToken()).isEqualTo(expected)
            }

            // Blank idToken fails closed.
            val customCredential =
                mockk<CustomCredential> {
                    every { type } returns PlayGoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                }
            coEvery { credentialManager.getCredential(context = context, request = any()) } returns
                mockk { every { credential } returns customCredential }
            val blankTokenGateway =
                CredentialManagerGoogleSignInGateway(
                    context = context,
                    webClientId = "web-client-id",
                    credentialManager = credentialManager,
                    nonceGenerator = { generateRawNonce() },
                    optionBuilder = { _, _ -> mockOption },
                    credentialParser = { GoogleIdTokenParts(idToken = "   ", displayLabel = "Sergio") },
                )
            assertThat(blankTokenGateway.requestGoogleIdToken()).isEqualTo(GoogleSignInResult.Failed)

            // Non-Google credential fails closed.
            val otherCredential = mockk<CustomCredential> { every { type } returns "other.type" }
            coEvery { credentialManager.getCredential(context = context, request = any()) } returns
                mockk { every { credential } returns otherCredential }
            assertThat(blankTokenGateway.requestGoogleIdToken()).isEqualTo(GoogleSignInResult.Failed)
        }

    @Test
    fun givenGoogleIdTokenParts_whenToString_thenRedactsSecrets() {
        val parts = GoogleIdTokenParts(idToken = "secret-jwt", displayLabel = "Sergio")

        assertThat(parts.toString()).doesNotContain("secret-jwt")
        assertThat(parts.toString()).doesNotContain("Sergio")
        assertThat(parts.toString()).contains("[REDACTED]")
    }
}
