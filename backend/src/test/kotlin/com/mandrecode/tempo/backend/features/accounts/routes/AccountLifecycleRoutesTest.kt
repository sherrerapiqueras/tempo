package com.mandrecode.tempo.backend.features.accounts.routes

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.http.AccountRateLimiters
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ProblemDetails
import com.mandrecode.tempo.backend.core.http.RollingWindowRateLimiter
import com.mandrecode.tempo.backend.features.accounts.domain.AccountDeletionParticipant
import com.mandrecode.tempo.backend.features.accounts.domain.AccountExportContributor
import com.mandrecode.tempo.backend.features.accounts.dto.AccountExportResponse
import com.mandrecode.tempo.backend.features.accounts.dto.AuthTokensResponse
import com.mandrecode.tempo.backend.features.accounts.dto.RefreshTokenRequest
import com.mandrecode.tempo.backend.module
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

class AccountLifecycleRoutesTest {
    @Test
    fun `GET export uses single read-only snapshot tx, sets nosniff, invokes contributors, and checks revocation`() =
        testApplication {
            var contributedScope: AccountTransactionScope? = null
            val contributor =
                AccountExportContributor { scope, builder ->
                    contributedScope = scope
                    builder.categories +=
                        buildJsonObject {
                            put("id", 10)
                            put("name", "Shared Groceries")
                            put("isDefault", false)
                            put("uid", "11111111-1111-4111-8111-111111111111")
                        }
                    builder.tasks +=
                        buildJsonObject {
                            put("id", 20)
                            put("title", "Milk")
                            put("categoryId", 10)
                        }
                }
            val harness = buildLifecycleHarness(exportContributors = listOf(contributor))
            application { module(harness.deps) }

            assertThat(client.get("/v1/account/export").status).isEqualTo(HttpStatusCode.Unauthorized)
            val created = createLifecycleAccount(client, harness.deps.json)
            linkGoogleAccount(client, harness.deps.json, created.accessToken, "valid-google-token")

            val txBeforeExport = harness.dbClient.accountTxCount
            val snapshotBeforeExport = harness.dbClient.snapshotTxCount
            val exportRes =
                client.get("/v1/account/export") {
                    header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                }
            assertThat(harness.dbClient.accountTxCount - txBeforeExport).isEqualTo(1)
            assertThat(harness.dbClient.snapshotTxCount - snapshotBeforeExport).isEqualTo(1)
            assertExportHttpResponse(exportRes, harness.deps.json, created, contributedScope)

            harness.store.devices.remove(UUID.fromString(created.deviceId))
            val revokedRes =
                client.get("/v1/account/export") {
                    header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                }
            assertThat(revokedRes.status).isEqualTo(HttpStatusCode.Unauthorized)
        }

    private suspend fun assertExportHttpResponse(
        exportRes: HttpResponse,
        json: Json,
        created: AuthTokensResponse,
        contributedScope: AccountTransactionScope?,
    ) {
        assertThat(exportRes.status).isEqualTo(HttpStatusCode.OK)
        assertThat(exportRes.headers[HttpHeaders.ContentDisposition])
            .isEqualTo("attachment; filename=\"tempo-cloud-export.json\"")
        assertThat(exportRes.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")
        assertThat(exportRes.headers["X-Content-Type-Options"]).isEqualTo("nosniff")

        val rawJson = exportRes.bodyAsText()
        assertThat(rawJson).doesNotContain("refreshToken")
        assertThat(rawJson).doesNotContain("refresh_token_hash")
        assertThat(rawJson).doesNotContain("opaque-sub-42")
        assertThat(rawJson).doesNotContain("isCurrent")
        assertThat(rawJson).contains("\"settings\":null")

        val rootObj = json.parseToJsonElement(rawJson).jsonObject
        assertThat(rootObj["backup"]?.jsonObject?.get("settings")).isEqualTo(JsonNull)
        val dto = json.decodeFromString<AccountExportResponse>(rawJson)
        assertThat(contributedScope?.accountId).isEqualTo(UUID.fromString(created.accountId))
        assertExportEnvelope(dto, created)
    }

    private fun assertExportEnvelope(
        dto: AccountExportResponse,
        created: AuthTokensResponse,
    ) {
        assertThat(dto.exportVersion).isEqualTo(1)
        assertThat(dto.exportedAt).isEqualTo("2026-06-01T12:30:45Z")
        assertThat(dto.account.accountId).isEqualTo(created.accountId)
        assertThat(dto.account.linkedProviders).containsExactly("google")
        assertThat(dto.devices).hasSize(1)
        assertThat(dto.devices.single().id).isEqualTo(created.deviceId)
        assertThat(dto.backup.schemaVersion).isEqualTo(2)
        assertThat(dto.backup.appVersion).isEqualTo("backend")
        assertThat(dto.backup.exportedAt).isEqualTo("2026-06-01T12:30:45")
        assertThat(dto.backup.categories).hasSize(1)
        assertThat(dto.backup.tasks).hasSize(1)
        assertThat(dto.backup.taskSections).isEmpty()
        assertThat(dto.backup.habits).isEmpty()
        assertThat(dto.backup.habitChains).isEmpty()
        assertThat(dto.backup.habitChainMembers).isEmpty()
        assertThat(dto.backup.focusSessions).isEmpty()
    }

    @Test
    fun `DELETE account invokes participants, cascades records, and rejects revoked callers`() =
        testApplication {
            var participantInvoked = false
            val participant = AccountDeletionParticipant { participantInvoked = true }
            val harness = buildLifecycleHarness(deletionParticipants = listOf(participant))
            application { module(harness.deps) }

            val created = createLifecycleAccount(client, harness.deps.json)
            linkGoogleAccount(client, harness.deps.json, created.accessToken, "valid-google-token")

            val txBeforeDelete = harness.dbClient.accountTxCount
            val deleteRes =
                client.delete("/v1/account") {
                    header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                }
            assertThat(deleteRes.status).isEqualTo(HttpStatusCode.NoContent)
            assertThat(harness.dbClient.accountTxCount - txBeforeDelete).isEqualTo(1)
            assertThat(participantInvoked).isTrue()
            assertThat(harness.store.accounts).isEmpty()
            assertThat(harness.store.devices).isEmpty()
            assertThat(harness.store.identities).isEmpty()

            val afterJwt =
                client.get("/v1/account") {
                    header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                }
            assertThat(afterJwt.status).isEqualTo(HttpStatusCode.Unauthorized)
            val afterRefresh =
                client.post("/v1/auth/refresh") {
                    contentType(ContentType.Application.Json)
                    setBody(
                        harness.deps.json.encodeToString(
                            RefreshTokenRequest.serializer(),
                            RefreshTokenRequest(created.refreshToken),
                        ),
                    )
                }
            assertThat(afterRefresh.status).isEqualTo(HttpStatusCode.Unauthorized)
        }

    @Test
    fun `export and delete enforce per-account rate limiting`() =
        testApplication {
            val tightLimiters =
                AccountRateLimiters(
                    accountCreate = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { LIFECYCLE_FIXED_NOW }),
                    tokenRefresh = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { LIFECYCLE_FIXED_NOW }),
                    deviceRevoke = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { LIFECYCLE_FIXED_NOW }),
                    accountExport = RollingWindowRateLimiter(1, 60.seconds, nowProvider = { LIFECYCLE_FIXED_NOW }),
                    accountDelete = RollingWindowRateLimiter(1, 60.seconds, nowProvider = { LIFECYCLE_FIXED_NOW }),
                    webAccountDelete = RollingWindowRateLimiter(1, 60.seconds, nowProvider = { LIFECYCLE_FIXED_NOW }),
                )
            val harness = buildLifecycleHarness(rateLimiters = tightLimiters)
            application { module(harness.deps) }

            val created = createLifecycleAccount(client, harness.deps.json)
            assertPerAccountLimits(client, harness.deps.json, created.accessToken)
        }

    private suspend fun assertPerAccountLimits(
        httpClient: HttpClient,
        json: Json,
        accessToken: String,
    ) {
        assertThat(
            httpClient
                .get("/v1/account/export") {
                    header(HttpHeaders.Authorization, "Bearer $accessToken")
                }.status,
        ).isEqualTo(HttpStatusCode.OK)
        val limitedExport =
            httpClient.get("/v1/account/export") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
            }
        assertThat(limitedExport.status).isEqualTo(HttpStatusCode.TooManyRequests)
        assertThat(limitedExport.headers[HttpHeaders.RetryAfter]).isEqualTo("60")
        assertThat(json.decodeFromString<ProblemDetails>(limitedExport.bodyAsText()).code)
            .isEqualTo(ErrorCode.RATE_LIMITED)

        assertThat(
            httpClient
                .delete("/v1/account") {
                    header(HttpHeaders.Authorization, "Bearer $accessToken")
                }.status,
        ).isEqualTo(HttpStatusCode.NoContent)
        val limitedDelete =
            httpClient.delete("/v1/account") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
            }
        assertThat(limitedDelete.status).isEqualTo(HttpStatusCode.TooManyRequests)
        assertThat(limitedDelete.headers[HttpHeaders.RetryAfter]).isEqualTo("60")
    }
}
