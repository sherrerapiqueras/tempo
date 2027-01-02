package com.mandrecode.tempo.backend.contract

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.http.ApiException
import com.mandrecode.tempo.backend.core.http.ConflictException
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.FieldError
import com.mandrecode.tempo.backend.core.http.ForbiddenException
import com.mandrecode.tempo.backend.core.http.InvalidRequestException
import com.mandrecode.tempo.backend.core.http.NotFoundException
import com.mandrecode.tempo.backend.core.http.RateLimitedException
import com.mandrecode.tempo.backend.core.http.ValidationException
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.sharing.application.InviteService
import com.mandrecode.tempo.backend.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryInviteCreatedResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryInviteDto
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryInviteListResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.InvitePreviewResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.InviteRedeemResponseDto
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.module
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.mockk
import org.junit.jupiter.api.Test
import java.util.UUID

class InviteRoutesContractTest {
    private val validator = BackendContractValidator.validator
    private val config = AppConfig.localDefaults()
    private val tokenService = TokenService.fromConfig(config)
    private val accountId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val deviceId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val categoryUid = UUID.fromString("550e8400-e29b-41d4-a716-446655440000")
    private val inviteId = UUID.fromString("77777777-7777-4777-8777-777777777777")
    private val sampleToken = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-abcde"

    private fun bearer(): String = "Bearer ${tokenService.issueAccessToken(accountId, deviceId).token}"

    private fun happyService(): InviteService {
        val service = mockk<InviteService>()
        val inviteDto =
            CategoryInviteDto(
                inviteId = inviteId.toString(),
                categoryUid = categoryUid.toString(),
                role = ShareableRole.EDITOR,
                createdAt = "2026-07-21T10:00:00Z",
                expiresAt = "2026-07-28T10:00:00Z",
                maxUses = 1,
                useCount = 0,
            )
        coEvery { service.createInvite(any(), categoryUid, any()) } returns
            CategoryInviteCreatedResponseDto(
                invite = inviteDto,
                token = sampleToken,
                inviteUrl = "https://tempo.mandrecode.com/invite#$sampleToken",
            )
        coEvery { service.listInvites(any(), categoryUid) } returns
            CategoryInviteListResponseDto(categoryUid.toString(), listOf(inviteDto))
        coEvery { service.revokeInvite(any(), categoryUid, inviteId) } returns Unit
        coEvery { service.previewInvite(any()) } returns
            InvitePreviewResponseDto(
                categoryName = "Groceries",
                categoryColor = "#4CAF50",
                categoryIcon = "shopping_cart",
                role = ShareableRole.EDITOR,
                expiresAt = "2026-07-28T10:00:00Z",
            )
        coEvery { service.redeemInvite(any(), any()) } returns
            InviteRedeemResponseDto(
                categoryUid = categoryUid.toString(),
                categoryName = "Groceries",
                role = ShareableRole.EDITOR,
                joinedAt = "2026-07-21T10:05:00Z",
            )
        return service
    }

    @Test
    fun `all 5 invite happy responses conform to OpenAPI 3_1`() =
        testApplication {
            application { module(AppDependencies.default(config = config, inviteService = happyService())) }

            val createRes =
                client.post("/v1/categories/$categoryUid/invites") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody("""{"role":"EDITOR","expiresInSeconds":604800,"maxUses":1}""")
                }
            assertThat(createRes.status).isEqualTo(HttpStatusCode.Created)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/invites",
                "POST",
                createRes.toContractSnapshot(),
            )

            val listRes =
                client.get("/v1/categories/$categoryUid/invites") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(listRes.status).isEqualTo(HttpStatusCode.OK)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/invites",
                "GET",
                listRes.toContractSnapshot(),
            )

            val revokeRes =
                client.delete("/v1/categories/$categoryUid/invites/$inviteId") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(revokeRes.status).isEqualTo(HttpStatusCode.NoContent)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/invites/{inviteId}",
                "DELETE",
                revokeRes.toContractSnapshot(),
            )

            val previewRes =
                client.post("/v1/invites/preview") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"token":"$sampleToken"}""")
                }
            assertThat(previewRes.status).isEqualTo(HttpStatusCode.OK)
            validator.assertValidResponse("/v1/invites/preview", "POST", previewRes.toContractSnapshot())

            val redeemRes =
                client.post("/v1/invites/redeem") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody("""{"token":"$sampleToken"}""")
                }
            assertThat(redeemRes.status).isEqualTo(HttpStatusCode.OK)
            validator.assertValidResponse("/v1/invites/redeem", "POST", redeemRes.toContractSnapshot())
        }

    @Test
    fun `owner invite management error responses conform to OpenAPI 3_1`() =
        testApplication {
            val service = mockk<InviteService>()
            val inboxUid = SyncConstants.INBOX_CATEGORY_UID
            coEvery { service.createInvite(any(), inboxUid, any()) } throws
                ApiException(ErrorCode.INBOX_NOT_SHAREABLE, "Default Inbox cannot be shared.")
            coEvery { service.createInvite(any(), categoryUid, any()) } throws
                ValidationException(listOf(FieldError("expiresInSeconds", "Out of range.")))
            coEvery { service.listInvites(any(), categoryUid) } throws ForbiddenException("Owner required.")
            coEvery { service.revokeInvite(any(), categoryUid, inviteId) } throws NotFoundException("Not found.")

            application { module(AppDependencies.default(config = config, inviteService = service)) }

            val inboxRes =
                client.post("/v1/categories/$inboxUid/invites") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody("""{"role":"EDITOR"}""")
                }
            assertThat(inboxRes.status).isEqualTo(HttpStatusCode.UnprocessableEntity)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/invites",
                "POST",
                inboxRes.toContractSnapshot(),
            )

            val invalidCreate =
                client.post("/v1/categories/$categoryUid/invites") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody("""{"role":"EDITOR","expiresInSeconds":10}""")
                }
            assertThat(invalidCreate.status).isEqualTo(HttpStatusCode.UnprocessableEntity)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/invites",
                "POST",
                invalidCreate.toContractSnapshot(),
            )

            val forbiddenList =
                client.get("/v1/categories/$categoryUid/invites") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(forbiddenList.status).isEqualTo(HttpStatusCode.Forbidden)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/invites",
                "GET",
                forbiddenList.toContractSnapshot(),
            )

            val notFoundRevoke =
                client.delete("/v1/categories/$categoryUid/invites/$inviteId") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(notFoundRevoke.status).isEqualTo(HttpStatusCode.NotFound)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/invites/{inviteId}",
                "DELETE",
                notFoundRevoke.toContractSnapshot(),
            )
        }

    @Test
    fun `preview and redeem error responses conform to OpenAPI 3_1`() =
        testApplication {
            val service = mockk<InviteService>()
            coEvery { service.previewInvite(any()) } throws InvalidRequestException("Missing token.")
            coEvery { service.redeemInvite(any(), any()) } throws ConflictException("Already member.")
            application { module(AppDependencies.default(config = config, inviteService = service)) }

            val badPreview =
                client.post("/v1/invites/preview") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"token":""}""")
                }
            assertThat(badPreview.status).isEqualTo(HttpStatusCode.BadRequest)
            validator.assertValidResponse("/v1/invites/preview", "POST", badPreview.toContractSnapshot())

            val conflictRedeem =
                client.post("/v1/invites/redeem") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody("""{"token":"$sampleToken"}""")
                }
            assertThat(conflictRedeem.status).isEqualTo(HttpStatusCode.Conflict)
            validator.assertValidResponse("/v1/invites/redeem", "POST", conflictRedeem.toContractSnapshot())
        }

    @Test
    fun `invite 401 and 429 responses conform to OpenAPI 3_1`() =
        testApplication {
            val service = mockk<InviteService>()
            coEvery { service.previewInvite(any()) } throws RateLimitedException(retryAfterSeconds = 12)
            application { module(AppDependencies.default(config = config, inviteService = service)) }

            val unauthorized =
                client.post("/v1/invites/redeem") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"token":"$sampleToken"}""")
                }
            assertThat(unauthorized.status).isEqualTo(HttpStatusCode.Unauthorized)
            validator.assertValidResponse("/v1/invites/redeem", "POST", unauthorized.toContractSnapshot())

            val rateLimited =
                client.post("/v1/invites/preview") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"token":"$sampleToken"}""")
                }
            assertThat(rateLimited.status).isEqualTo(HttpStatusCode.TooManyRequests)
            validator.assertValidResponse("/v1/invites/preview", "POST", rateLimited.toContractSnapshot())
        }
}
