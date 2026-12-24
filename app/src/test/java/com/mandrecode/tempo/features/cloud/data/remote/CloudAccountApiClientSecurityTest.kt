package com.mandrecode.tempo.features.cloud.data.remote

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.cloud.domain.model.AccountLinkResult
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccountSummary
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.GoogleIdTokenCredential
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.model.LinkOutcome
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test
import kotlin.time.Instant

class CloudAccountApiClientSecurityTest {
    private val baseUrl = "https://api.tempo.test/"
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    private fun clientWith(engine: MockEngine): HttpClient =
        HttpClient(engine) {
            expectSuccess = false
            install(ContentNegotiation) {
                json(
                    Json {
                        ignoreUnknownKeys = true
                        explicitNulls = false
                    },
                )
            }
        }

    @Test
    fun givenAuthDtos_whenFormattedAsString_thenRedactsTokensAndIdentifiers() {
        val refreshDto = RefreshTokenRequestDto(refreshToken = "secret-refresh-token")
        val authDto =
            AuthTokenResponseDto(
                accountId = "acc-1",
                deviceId = "dev-1",
                accessToken = "secret-access-token",
                refreshToken = "secret-refresh-token",
                tokenType = "Bearer",
                expiresAt = "2026-12-22T21:00:00Z",
            )
        val summaryDto =
            AccountSummaryResponseDto(
                accountId = "acc-secret-id",
                createdAt = "2026-12-20T10:00:00Z",
                linkedProviders = listOf("google"),
                deviceCount = 2,
            )

        assertThat(refreshDto.toString()).doesNotContain("secret-refresh-token")
        assertThat(refreshDto.toString()).contains("[REDACTED]")
        assertThat(authDto.toString()).doesNotContain("secret-access-token")
        assertThat(authDto.toString()).doesNotContain("secret-refresh-token")
        assertThat(authDto.toString()).contains("[REDACTED]")
        assertThat(summaryDto.toString()).doesNotContain("acc-secret-id")
        assertThat(summaryDto.toString()).contains("[REDACTED]")
    }

    @Test
    fun givenLinkingDtos_whenFormattedAsString_thenRedactsTokensNoncesAndIdentifiers() {
        val linkReqDto =
            LinkIdentityRequestDto(
                provider = "google",
                idToken = "secret-link-id-token",
                confirmMerge = true,
                nonce = "secret-link-nonce",
            )
        val linkRespDto =
            LinkIdentityResponseDto(
                outcome = "MERGED",
                accountId = "acc-merged-id",
                linkedProviders = listOf("google"),
                deviceId = "dev-merged-id",
                accessToken = "secret-merged-access",
                refreshToken = "secret-merged-refresh",
                tokenType = "Bearer",
                expiresAt = "2026-12-22T22:00:00Z",
            )
        val signInReqDto =
            SignInRequestDto(
                provider = "google",
                idToken = "secret-signin-id-token",
                nonce = "secret-signin-nonce",
            )

        assertThat(linkReqDto.toString()).doesNotContain("secret-link-id-token")
        assertThat(linkReqDto.toString()).doesNotContain("secret-link-nonce")
        assertThat(linkReqDto.toString()).contains("[REDACTED]")
        assertThat(linkReqDto.copy(nonce = null).toString()).contains("nonce=null")
        assertThat(linkRespDto.toString()).doesNotContain("acc-merged-id")
        assertThat(linkRespDto.toString()).doesNotContain("dev-merged-id")
        assertThat(linkRespDto.toString()).doesNotContain("secret-merged-access")
        assertThat(linkRespDto.toString()).doesNotContain("secret-merged-refresh")
        assertThat(linkRespDto.toString()).contains("[REDACTED]")
        assertThat(signInReqDto.toString()).doesNotContain("secret-signin-id-token")
        assertThat(signInReqDto.toString()).doesNotContain("secret-signin-nonce")
        assertThat(signInReqDto.toString()).contains("[REDACTED]")
        assertThat(signInReqDto.copy(nonce = null).toString()).contains("nonce=null")
    }

    @Test
    fun givenDomainModels_whenFormattedAsString_thenRedactsTokensNoncesIdentifiersAndLabels() {
        val account = CloudAccount(accountId = "acc-1", deviceId = "dev-1", localDisplayLabel = "Sergio")
        val summary =
            CloudAccountSummary(
                accountId = "acc-secret-id",
                createdAt = Instant.parse("2026-12-20T10:00:00Z"),
                linkedProviders = listOf(IdentityProvider.GOOGLE),
                deviceCount = 2,
            )
        val linkResult =
            AccountLinkResult(
                outcome = LinkOutcome.SWITCHED,
                accountId = "acc-secret-id",
                linkedProviders = listOf(IdentityProvider.GOOGLE),
                credential =
                    CloudCredential(
                        accountId = "acc-secret-id",
                        deviceId = "dev-secret-id",
                        accessToken = "secret-cred-access",
                        refreshToken = "secret-cred-refresh",
                        expiresAt = Instant.parse("2026-12-22T22:00:00Z"),
                    ),
            )
        val googleCred =
            GoogleIdTokenCredential(
                idToken = "secret-google-id-token",
                displayLabel = "Sergio",
                rawNonce = "secret-google-nonce",
            )

        assertThat(account.toString()).doesNotContain("acc-1")
        assertThat(account.toString()).doesNotContain("dev-1")
        assertThat(account.toString()).doesNotContain("Sergio")
        assertThat(summary.toString()).doesNotContain("acc-secret-id")
        assertThat(linkResult.toString()).doesNotContain("acc-secret-id")
        assertThat(linkResult.toString()).doesNotContain("secret-cred-access")
        assertThat(linkResult.toString()).doesNotContain("secret-cred-refresh")
        assertThat(googleCred.toString()).doesNotContain("secret-google-id-token")
        assertThat(googleCred.toString()).doesNotContain("secret-google-nonce")
        assertThat(googleCred.toString()).doesNotContain("Sergio")
        assertThat(googleCred.copy(rawNonce = null).toString()).contains("rawNonce=null")
    }

    @Test
    fun givenOptionalNonce_whenLinkingAndSigningIn_thenSendsRawNonceAndOmitsWhenBlankOrNull() =
        runTest {
            val capturedBodies = mutableListOf<String>()
            val engine =
                MockEngine { request ->
                    capturedBodies += request.body.toByteArray().decodeToString()
                    val body =
                        if (request.url.encodedPath == CloudAccountApiClient.ACCOUNT_LINK_PATH) {
                            """{"outcome":"LINKED","accountId":"acc-1","linkedProviders":["google"]}"""
                        } else {
                            """
                            {
                              "accountId": "acc-1",
                              "deviceId": "dev-1",
                              "accessToken": "access-1",
                              "refreshToken": "refresh-1",
                              "tokenType": "Bearer",
                              "expiresAt": "2026-12-22T22:00:00Z"
                            }
                            """.trimIndent()
                        }
                    respond(content = body, status = HttpStatusCode.OK, headers = jsonHeaders)
                }
            val apiClient = CloudAccountApiClient(clientWith(engine), baseUrl)

            apiClient.linkIdentity("at", IdentityProvider.GOOGLE, "tok-1", nonce = "  raw-nonce-1  ")
            apiClient.linkIdentity("at", IdentityProvider.GOOGLE, "tok-2", nonce = "   ")
            apiClient.linkIdentity("at", IdentityProvider.GOOGLE, "tok-3", nonce = null)
            apiClient.signIn(IdentityProvider.GOOGLE, "tok-4", nonce = "  raw-nonce-2  ")
            apiClient.signIn(IdentityProvider.GOOGLE, "tok-5", nonce = "   ")
            apiClient.signIn(IdentityProvider.GOOGLE, "tok-6", nonce = null)

            assertThat(capturedBodies[0]).contains(""""nonce":"raw-nonce-1"""")
            assertThat(capturedBodies[1]).doesNotContain("nonce")
            assertThat(capturedBodies[2]).doesNotContain("nonce")
            assertThat(capturedBodies[3]).contains(""""nonce":"raw-nonce-2"""")
            assertThat(capturedBodies[4]).doesNotContain("nonce")
            assertThat(capturedBodies[5]).doesNotContain("nonce")
        }
}
