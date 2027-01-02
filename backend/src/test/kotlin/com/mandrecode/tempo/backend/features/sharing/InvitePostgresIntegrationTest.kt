package com.mandrecode.tempo.backend.features.sharing

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.DatabaseHealthCheck
import com.mandrecode.tempo.backend.core.db.PostgresDatabaseClient
import com.mandrecode.tempo.backend.core.db.PostgresTestHarness
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ProblemDetails
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryInviteCreatedResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryInviteListResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.InvitePreviewResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.InviteRedeemResponseDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPullResponseDto
import com.mandrecode.tempo.backend.module
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID
import kotlin.time.Instant

@Tag("integration")
@Testcontainers
class InvitePostgresIntegrationTest {
    @Container
    private val postgres: PostgreSQLContainer = PostgresTestHarness.createContainer()

    private lateinit var dbClient: PostgresDatabaseClient
    private lateinit var accountRepo: PostgresAccountRepository
    private lateinit var config: AppConfig
    private lateinit var tokenService: TokenService
    private val json = AppDependencies.defaultJson()

    private data class UserSession(
        val accountId: UUID,
        val deviceId: UUID,
        val bearer: String,
    )

    @BeforeEach
    fun setUp() {
        PostgresTestHarness.provisionAndMigrate(postgres)
        dbClient = PostgresTestHarness.createAppClient(postgres, maximumPoolSize = 8)
        accountRepo = PostgresAccountRepository(dbClient)
        config = AppConfig.localDefaults()
        tokenService = TokenService.fromConfig(config)
    }

    @AfterEach
    fun tearDown() {
        if (::dbClient.isInitialized) {
            dbClient.close()
        }
    }

    private fun testDeps(): AppDependencies =
        AppDependencies.withDatabase(
            config = config,
            databaseClient = dbClient,
            databaseHealthCheck = DatabaseHealthCheck(dbClient),
        )

    private suspend fun createUser(): UserSession {
        val accountId = UUID.randomUUID()
        val deviceId = UUID.randomUUID()
        accountRepo.createWithInitialDevice(
            accountId = accountId,
            deviceId = deviceId,
            refreshTokenHash = "hash-$deviceId",
            now = Instant.parse("2026-07-21T10:00:00Z"),
        )
        val token = tokenService.issueAccessToken(accountId, deviceId).token
        return UserSession(accountId, deviceId, "Bearer $token")
    }

    private suspend fun HttpClient.share(
        bearer: String,
        categoryUid: UUID,
        name: String,
    ) {
        val res =
            post("/v1/categories/$categoryUid/share") {
                header(HttpHeaders.Authorization, bearer)
                contentType(ContentType.Application.Json)
                setBody("""{"name":"$name","color":"#4CAF50","icon":"cart"}""")
            }
        assertThat(res.status).isEqualTo(HttpStatusCode.OK)
    }

    private suspend fun HttpClient.createInvite(
        bearer: String,
        categoryUid: UUID,
        body: String = """{"role":"EDITOR","expiresInSeconds":604800,"maxUses":1}""",
    ): CategoryInviteCreatedResponseDto {
        val res =
            post("/v1/categories/$categoryUid/invites") {
                header(HttpHeaders.Authorization, bearer)
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        assertThat(res.status).isEqualTo(HttpStatusCode.Created)
        return json.decodeFromString(CategoryInviteCreatedResponseDto.serializer(), res.bodyAsText())
    }

    private suspend fun HttpClient.previewToken(token: String) =
        post("/v1/invites/preview") {
            contentType(ContentType.Application.Json)
            setBody("""{"token":"$token"}""")
        }

    private suspend fun HttpClient.redeemToken(
        bearer: String,
        token: String,
    ) = post("/v1/invites/redeem") {
        header(HttpHeaders.Authorization, bearer)
        contentType(ContentType.Application.Json)
        setBody("""{"token":"$token"}""")
    }

    private suspend fun HttpClient.listActiveInvites(
        bearer: String,
        categoryUid: UUID,
    ): CategoryInviteListResponseDto {
        val res =
            get("/v1/categories/$categoryUid/invites") {
                header(HttpHeaders.Authorization, bearer)
            }
        assertThat(res.status).isEqualTo(HttpStatusCode.OK)
        return json.decodeFromString(CategoryInviteListResponseDto.serializer(), res.bodyAsText())
    }

    private suspend fun countInvitesDirect(accountId: UUID?): Int? =
        if (accountId == null) {
            dbClient.inSystemTransaction {
                transaction.exec(
                    stmt = "SELECT COUNT(*) FROM public.category_invites",
                    explicitStatementType = StatementType.SELECT,
                ) { rs -> if (rs.next()) rs.getInt(1) else -1 }
            }
        } else {
            dbClient.inAccountTransaction(accountId) {
                transaction.exec(
                    stmt = "SELECT COUNT(*) FROM public.category_invites",
                    explicitStatementType = StatementType.SELECT,
                ) { rs -> if (rs.next()) rs.getInt(1) else -1 }
            }
        }

    @Test
    fun `RLS isolates category_invites to OWNER and stores only peppered token hash`() =
        testApplication {
            application { module(testDeps()) }
            val owner = createUser()
            val editor = createUser()
            val outsider = createUser()
            val categoryUid = UUID.randomUUID()

            client.share(owner.bearer, categoryUid, "Groceries")
            val created = client.createInvite(owner.bearer, categoryUid)
            val inviteId = UUID.fromString(created.invite.inviteId)
            assertThat(client.redeemToken(editor.bearer, created.token).status).isEqualTo(HttpStatusCode.OK)

            val unlimited =
                client.createInvite(
                    owner.bearer,
                    categoryUid,
                    """{"role":"VIEWER","expiresInSeconds":604800,"maxUses":null}""",
                )
            assertThat(unlimited.invite.maxUses).isNull()

            val storedHash =
                dbClient.inAccountTransaction(owner.accountId) {
                    transaction.exec(
                        stmt = "SELECT token_hash FROM public.category_invites WHERE id = '$inviteId'::uuid",
                        explicitStatementType = StatementType.SELECT,
                    ) { rs -> if (rs.next()) rs.getString(1) else null }
                }
            assertThat(storedHash).hasLength(64)
            assertThat(storedHash).doesNotContain(created.token)
            assertThat(countInvitesDirect(null)).isEqualTo(0)
            assertThat(countInvitesDirect(editor.accountId)).isEqualTo(0)
            assertThat(countInvitesDirect(outsider.accountId)).isEqualTo(0)
            assertThat(
                client
                    .get("/v1/categories/$categoryUid/invites") {
                        header(HttpHeaders.Authorization, editor.bearer)
                    }.status,
            ).isEqualTo(HttpStatusCode.Forbidden)
            assertThat(
                client
                    .get("/v1/categories/$categoryUid/invites") {
                        header(HttpHeaders.Authorization, outsider.bearer)
                    }.status,
            ).isEqualTo(HttpStatusCode.NotFound)
        }

    @Test
    fun `preview, redeem, sync pull visibility, 409 without use increment, and revoke work end to end`() =
        testApplication {
            application { module(testDeps()) }
            val owner = createUser()
            val member = createUser()
            val categoryUid = UUID.randomUUID()
            client.share(owner.bearer, categoryUid, "Shared List")
            val created =
                client.createInvite(
                    owner.bearer,
                    categoryUid,
                    """{"role":"EDITOR","expiresInSeconds":604800,"maxUses":2}""",
                )

            val previewRes = client.previewToken(created.token)
            assertThat(previewRes.status).isEqualTo(HttpStatusCode.OK)
            assertThat(previewRes.bodyAsText()).doesNotContain(categoryUid.toString())
            val preview = json.decodeFromString(InvitePreviewResponseDto.serializer(), previewRes.bodyAsText())
            assertThat(preview.categoryName).isEqualTo("Shared List")

            assertThat(client.redeemToken(owner.bearer, created.token).status).isEqualTo(HttpStatusCode.Conflict)
            val redeemRes = client.redeemToken(member.bearer, created.token)
            assertThat(redeemRes.status).isEqualTo(HttpStatusCode.OK)
            val redeemed = json.decodeFromString(InviteRedeemResponseDto.serializer(), redeemRes.bodyAsText())
            assertThat(redeemed.categoryUid).isEqualTo(categoryUid.toString())

            val pullRes = client.get("/v1/sync/pull") { header(HttpHeaders.Authorization, member.bearer) }
            val pulled = json.decodeFromString(SyncPullResponseDto.serializer(), pullRes.bodyAsText())
            assertThat(pulled.memberships.map { it.categoryUid }).contains(categoryUid.toString())

            val listed = client.listActiveInvites(owner.bearer, categoryUid)
            assertThat(listed.invites).hasSize(1)
            assertThat(listed.invites.single().useCount).isEqualTo(1)

            val revokeUrl = "/v1/categories/$categoryUid/invites/${created.invite.inviteId}"
            assertThat(client.delete(revokeUrl) { header(HttpHeaders.Authorization, owner.bearer) }.status)
                .isEqualTo(HttpStatusCode.NoContent)
            assertThat(client.delete(revokeUrl) { header(HttpHeaders.Authorization, owner.bearer) }.status)
                .isEqualTo(HttpStatusCode.NotFound)
            assertThat(client.previewToken(created.token).status).isEqualTo(HttpStatusCode.NotFound)
            assertThat(client.redeemToken(member.bearer, created.token).status).isEqualTo(HttpStatusCode.NotFound)
        }

    @Test
    fun `concurrent maxUses=1 redemptions grant exactly one membership`() =
        testApplication {
            application { module(testDeps()) }
            val owner = createUser()
            val userA = createUser()
            val userB = createUser()
            val categoryUid = UUID.randomUUID()

            client.share(owner.bearer, categoryUid, "Race List")
            val created = client.createInvite(owner.bearer, categoryUid)

            val results =
                coroutineScope {
                    listOf(userA, userB)
                        .map { user -> async { client.redeemToken(user.bearer, created.token).status } }
                        .awaitAll()
                }
            assertThat(results).containsExactly(HttpStatusCode.OK, HttpStatusCode.NotFound)
            assertThat(client.listActiveInvites(owner.bearer, categoryUid).invites).isEmpty()
        }

    @Test
    fun `unshare and account deletion purge or revoke category_invites`() =
        testApplication {
            application { module(testDeps()) }
            val owner1 = createUser()
            val member = createUser()
            val catUnshare = UUID.randomUUID()
            val catTransfer = UUID.randomUUID()
            val catSole = UUID.randomUUID()

            client.share(owner1.bearer, catUnshare, "Unshare Me")
            val unshareInvite = client.createInvite(owner1.bearer, catUnshare)
            assertThat(
                client
                    .delete("/v1/categories/$catUnshare/share") {
                        header(HttpHeaders.Authorization, owner1.bearer)
                    }.status,
            ).isEqualTo(HttpStatusCode.NoContent)
            assertThat(client.previewToken(unshareInvite.token).status).isEqualTo(HttpStatusCode.NotFound)

            client.share(owner1.bearer, catTransfer, "Transfer Me")
            val joinInvite =
                client.createInvite(
                    owner1.bearer,
                    catTransfer,
                    """{"role":"EDITOR","expiresInSeconds":604800,"maxUses":5}""",
                )
            assertThat(client.redeemToken(member.bearer, joinInvite.token).status).isEqualTo(HttpStatusCode.OK)

            client.share(owner1.bearer, catSole, "Sole Me")
            val soleInvite = client.createInvite(owner1.bearer, catSole)

            assertThat(
                client.delete("/v1/account") { header(HttpHeaders.Authorization, owner1.bearer) }.status,
            ).isEqualTo(HttpStatusCode.NoContent)

            val transferPreview = client.previewToken(joinInvite.token)
            assertThat(transferPreview.status).isEqualTo(HttpStatusCode.NotFound)
            val transferProblem = json.decodeFromString(ProblemDetails.serializer(), transferPreview.bodyAsText())
            assertThat(transferProblem.code).isEqualTo(ErrorCode.NOT_FOUND)
            assertThat(client.previewToken(soleInvite.token).status).isEqualTo(HttpStatusCode.NotFound)
            assertThat(client.listActiveInvites(member.bearer, catTransfer).invites).isEmpty()
        }

    @Test
    fun `expired invites and tombstoned categories return uniform 404 on preview and redeem`() =
        testApplication {
            application { module(testDeps()) }
            val owner = createUser()
            val outsider = createUser()
            val catUid = UUID.randomUUID()
            client.share(owner.bearer, catUid, "Expiring List")
            val expiring = client.createInvite(owner.bearer, catUid)
            val expId = UUID.fromString(expiring.invite.inviteId)

            dbClient.inAccountTransaction(owner.accountId) {
                transaction.exec(
                    stmt =
                        "UPDATE public.category_invites " +
                            "SET created_at = NOW() - INTERVAL '2 hours', " +
                            "expires_at = NOW() - INTERVAL '1 hour' " +
                            "WHERE id = '$expId'::uuid",
                    explicitStatementType = StatementType.UPDATE,
                )
            }
            assertThat(client.listActiveInvites(owner.bearer, catUid).invites).isEmpty()
            assertThat(client.previewToken(expiring.token).status).isEqualTo(HttpStatusCode.NotFound)
            assertThat(client.redeemToken(owner.bearer, expiring.token).status).isEqualTo(HttpStatusCode.NotFound)
            assertThat(client.redeemToken(outsider.bearer, expiring.token).status).isEqualTo(HttpStatusCode.NotFound)

            val activeForDeleted = client.createInvite(owner.bearer, catUid)
            dbClient.inAccountTransaction(owner.accountId) {
                transaction.exec(
                    stmt = "DELETE FROM public.sync_categories WHERE uid = '$catUid'::uuid",
                    explicitStatementType = StatementType.DELETE,
                )
                transaction.exec(
                    stmt =
                        "INSERT INTO public.sync_tombstones " +
                            "(uid, entity_type, category_uid, version, deleted_at_ms, " +
                            "purged_after, change_txid, change_seq) " +
                            "VALUES ('$catUid'::uuid, 'CATEGORY', '$catUid'::uuid, 2, 1000, " +
                            "NOW() + INTERVAL '180 days', pg_current_xact_id(), " +
                            "nextval('public.sync_change_seq'))",
                    explicitStatementType = StatementType.INSERT,
                )
            }
            assertThat(client.previewToken(activeForDeleted.token).status).isEqualTo(HttpStatusCode.NotFound)
            assertThat(client.redeemToken(outsider.bearer, activeForDeleted.token).status)
                .isEqualTo(HttpStatusCode.NotFound)
        }

    @Test
    fun `account merge rewrites created_by and subsequent owner transfer revokes the invite`() =
        testApplication {
            application { module(testDeps()) }
            val source = createUser()
            val target = createUser()
            val member = createUser()
            val catUid = UUID.randomUUID()
            client.share(source.bearer, catUid, "Merged List")
            val created =
                client.createInvite(
                    source.bearer,
                    catUid,
                    """{"role":"EDITOR","expiresInSeconds":604800,"maxUses":5}""",
                )
            val inviteId = UUID.fromString(created.invite.inviteId)
            assertThat(client.redeemToken(member.bearer, created.token).status).isEqualTo(HttpStatusCode.OK)

            dbClient.inAccountTransaction(source.accountId) {
                transaction.exec(
                    stmt =
                        "SELECT public.merge_category_memberships(" +
                            "'${source.accountId}'::uuid, '${target.accountId}'::uuid)",
                    explicitStatementType = StatementType.SELECT,
                )
            }
            val createdByAfterMerge =
                dbClient.inAccountTransaction(target.accountId) {
                    transaction.exec(
                        stmt = "SELECT created_by::text FROM public.category_invites WHERE id = '$inviteId'::uuid",
                        explicitStatementType = StatementType.SELECT,
                    ) { rs -> if (rs.next()) rs.getString(1) else null }
                }
            assertThat(createdByAfterMerge).isEqualTo(target.accountId.toString())
            assertThat(client.previewToken(created.token).status).isEqualTo(HttpStatusCode.OK)

            assertThat(
                client.delete("/v1/account") { header(HttpHeaders.Authorization, target.bearer) }.status,
            ).isEqualTo(HttpStatusCode.NoContent)
            assertThat(client.previewToken(created.token).status).isEqualTo(HttpStatusCode.NotFound)
        }

    @Test
    fun `redeem_category_invite rejects null now parameter with SQLSTATE 22004`() =
        testApplication {
            application { module(testDeps()) }
            val user = createUser()
            val error =
                assertThrows<Throwable> {
                    dbClient.inAccountTransaction(user.accountId) {
                        transaction.exec(
                            stmt = "SELECT * FROM public.redeem_category_invite('${"0".repeat(64)}', NULL)",
                            explicitStatementType = StatementType.SELECT,
                        ) { rs -> rs.next() }
                    }
                }
            assertThat(PostgresTestHarness.extractSqlState(error)).isEqualTo("22004")
        }
}
