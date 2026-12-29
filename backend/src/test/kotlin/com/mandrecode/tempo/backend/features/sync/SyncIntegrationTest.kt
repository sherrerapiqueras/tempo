package com.mandrecode.tempo.backend.features.sync

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.HikariDataSourceFactory
import com.mandrecode.tempo.backend.core.db.PostgresDatabaseClient
import com.mandrecode.tempo.backend.core.db.PostgresTestHarness
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ProblemDetails
import com.mandrecode.tempo.backend.core.observability.BackendMetrics
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresDeviceRepository
import com.mandrecode.tempo.backend.features.sync.application.SyncService
import com.mandrecode.tempo.backend.features.sync.application.SyncStores
import com.mandrecode.tempo.backend.features.sync.data.repository.PostgresCategoryMembershipRepository
import com.mandrecode.tempo.backend.features.sync.data.repository.PostgresSyncIdempotencyRepository
import com.mandrecode.tempo.backend.features.sync.data.repository.PostgresSyncQueryRepository
import com.mandrecode.tempo.backend.features.sync.data.repository.PostgresSyncWriteRepository
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncPurgeMaintenance
import com.mandrecode.tempo.backend.features.sync.data.table.SyncCategoriesTable
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCursorPayload
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOutcome
import com.mandrecode.tempo.backend.features.sync.domain.service.SyncCursorCodec
import com.mandrecode.tempo.backend.features.sync.dto.SyncPullResponseDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPushResponseDto
import com.mandrecode.tempo.backend.module
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.insert
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

@Tag("integration")
@Testcontainers
class SyncIntegrationTest {
    @Container
    private val postgres: PostgreSQLContainer = PostgresTestHarness.createContainer()

    private lateinit var client: PostgresDatabaseClient
    private lateinit var accountRepo: PostgresAccountRepository
    private lateinit var deviceRepo: PostgresDeviceRepository
    private lateinit var membershipRepo: PostgresCategoryMembershipRepository
    private lateinit var queryRepo: PostgresSyncQueryRepository
    private lateinit var writeRepo: PostgresSyncWriteRepository
    private lateinit var idempotencyRepo: PostgresSyncIdempotencyRepository
    private lateinit var config: AppConfig
    private lateinit var tokenService: TokenService
    private lateinit var cursorCodec: SyncCursorCodec
    private lateinit var nowRef: AtomicReference<Instant>

    private val json = AppDependencies.defaultJson()
    private val baseTime = Instant.parse("2026-07-21T10:00:00Z")
    private val baseMs = baseTime.toEpochMilliseconds()

    @BeforeEach
    fun setUp() {
        PostgresTestHarness.provisionAndMigrate(postgres)
        client = PostgresTestHarness.createAppClient(postgres, maximumPoolSize = 6)
        accountRepo = PostgresAccountRepository(client)
        deviceRepo = PostgresDeviceRepository(client)
        membershipRepo = PostgresCategoryMembershipRepository()
        queryRepo = PostgresSyncQueryRepository(membershipRepo)
        writeRepo = PostgresSyncWriteRepository()
        idempotencyRepo = PostgresSyncIdempotencyRepository()
        config = AppConfig.localDefaults()
        tokenService = TokenService.fromConfig(config)
        cursorCodec = SyncCursorCodec(config.authTokenPepper)
        nowRef = AtomicReference(baseTime)
    }

    @AfterEach
    fun tearDown() {
        if (::client.isInitialized) {
            client.close()
        }
    }

    private fun testDeps(): AppDependencies {
        val metrics = mockk<BackendMetrics>(relaxed = true)
        val syncService =
            SyncService(
                stores =
                    SyncStores(
                        databaseClient = client,
                        devices = deviceRepo,
                        memberships = membershipRepo,
                        queryRepository = queryRepo,
                        writeRepository = writeRepo,
                        idempotencyRepository = idempotencyRepo,
                    ),
                cursorCodec = cursorCodec,
                metrics = metrics,
                json = json,
                clock = { nowRef.get() },
            )
        return AppDependencies.default(
            config = config,
            tokenService = tokenService,
            metrics = metrics,
            syncService = syncService,
        )
    }

    private suspend fun createIdentity(): Pair<UUID, String> {
        val account = accountRepo.create(now = baseTime)
        val device =
            deviceRepo.register(
                accountId = account.id,
                refreshTokenHash = "hash-${account.id}",
                now = baseTime,
            )
        val jwt = "Bearer ${tokenService.issueAccessToken(account.id, device.id).token}"
        return account.id to jwt
    }

    private suspend fun createAdditionalDeviceJwt(accountId: UUID): String {
        val device =
            deviceRepo.register(
                accountId = accountId,
                refreshTokenHash = "hash-${UUID.randomUUID()}",
                now = baseTime,
            )
        return "Bearer ${tokenService.issueAccessToken(accountId, device.id).token}"
    }

    private suspend fun seedSharedCategory(
        ownerId: UUID,
        categoryUid: UUID = UUID.randomUUID(),
        name: String = "Groceries",
    ): UUID {
        client.inAccountTransaction(ownerId) {
            val stamp = writeRepo.allocateChangeStamp(this)
            membershipRepo.upsertMembership(this, categoryUid, CategoryRole.OWNER, baseTime)
            SyncCategoriesTable.insert { row ->
                row[uid] = categoryUid
                row[SyncCategoriesTable.name] = name
                row[color] = "#4CAF50"
                row[icon] = "cart"
                row[sectionsEnabled] = true
                row[rank] = "a0"
                row[createdAtMs] = baseMs
                row[updatedAtMs] = baseMs
                row[version] = 1
                row[fieldMeta] = "{}"
                row[changeTxid] = stamp.txid
                row[changeSeq] = stamp.seq
            }
        }
        return categoryUid
    }

    private suspend fun grantMembership(
        accountId: UUID,
        categoryUid: UUID,
        role: CategoryRole,
    ) {
        client.inAccountTransaction(accountId) {
            membershipRepo.upsertMembership(this, categoryUid, role, nowRef.get())
        }
    }

    private fun taskCreateJson(
        uid: UUID,
        categoryUid: UUID,
        title: String,
        clientUpdatedAt: Long = baseMs,
        sectionUid: UUID? = null,
        parentTaskUid: UUID? = null,
        nextInstanceUid: UUID? = null,
    ): String {
        val sec = sectionUid?.let { "\"$it\"" } ?: "null"
        val parent = parentTaskUid?.let { "\"$it\"" } ?: "null"
        val next = nextInstanceUid?.let { "\"$it\"" } ?: "null"
        return """
            {
              "uid": "$uid",
              "entityType": "TASK",
              "operation": "UPSERT",
              "baseVersion": 0,
              "clientUpdatedAt": $clientUpdatedAt,
              "patch": {
                "title": "$title",
                "description": "",
                "isCompleted": false,
                "completedAt": null,
                "categoryUid": "$categoryUid",
                "sectionUid": $sec,
                "parentTaskUid": $parent,
                "priority": "MEDIUM",
                "reminderDate": null,
                "periodicity": null,
                "periodicityInterval": 1,
                "repeatDays": null,
                "monthDayOption": null,
                "periodicityEndDate": null,
                "rank": "a0",
                "nextInstanceUid": $next,
                "spawnEpoch": 0
              }
            }
            """.trimIndent()
    }

    private fun pushEnvelope(
        mutationsJson: String,
        cursor: String? = null,
        idempotencyKey: UUID = UUID.randomUUID(),
    ): String {
        val cursorField = cursor?.let { """"cursor": "$it",""" }.orEmpty()
        return """{"idempotencyKey":"$idempotencyKey",$cursorField"mutations":[$mutationsJson]}"""
    }

    private fun deleteJson(
        uid: UUID,
        entityType: String,
        clientUpdatedAt: Long,
    ): String = """{"uid":"$uid","entityType":"$entityType","operation":"DELETE","clientUpdatedAt":$clientUpdatedAt}"""

    private suspend fun ApplicationTestBuilder.pushRaw(
        jwt: String,
        body: String,
    ): Pair<HttpStatusCode, String> {
        val res =
            client.post("/v1/sync/push") {
                header(HttpHeaders.Authorization, jwt)
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        return res.status to res.bodyAsText()
    }

    private suspend fun ApplicationTestBuilder.pull(
        jwt: String,
        cursor: String? = null,
        limit: Int = 100,
        fullResync: Boolean = false,
    ): SyncPullResponseDto {
        val query =
            buildList {
                cursor?.let { add("cursor=$it") }
                add("limit=$limit")
                if (fullResync) add("fullResync=true")
            }.joinToString("&")
        val res = client.get("/v1/sync/pull?$query") { header(HttpHeaders.Authorization, jwt) }
        assertThat(res.status).isEqualTo(HttpStatusCode.OK)
        return json.decodeFromString(SyncPullResponseDto.serializer(), res.bodyAsText())
    }

    private fun insertUncommittedTask(
        tx: Connection,
        taskUid: UUID,
        catUid: UUID,
    ) {
        val stamp =
            tx.createStatement().use { st ->
                val sql = "SELECT pg_catalog.pg_current_xact_id()::text, nextval('public.sync_change_seq')"
                st.executeQuery(sql).use { rs ->
                    rs.next()
                    rs.getString(1) to rs.getLong(2)
                }
            }
        val insertSql =
            """
            INSERT INTO public.sync_tasks (
                uid, category_uid, title, description, is_completed,
                periodicity_interval, rank, spawn_epoch,
                created_at_ms, updated_at_ms, version, field_meta,
                change_txid, change_seq
            ) VALUES (?::uuid, ?::uuid, 'From T1', '', false, 1, 'a0', 0, ?, ?, 1, '{}'::jsonb, ?::xid8, ?)
            """.trimIndent()
        tx.prepareStatement(insertSql).use { ps ->
            ps.setString(1, taskUid.toString())
            ps.setString(2, catUid.toString())
            ps.setLong(3, baseMs)
            ps.setLong(4, baseMs)
            ps.setString(5, stamp.first)
            ps.setLong(6, stamp.second)
            ps.executeUpdate()
        }
    }

    @Test
    fun `paged pull returns upserts and tombstones and newly joined category backfills cleanly`() =
        testApplication {
            application { module(testDeps()) }
            val (ownerId, ownerJwt) = createIdentity()
            val (joinerId, joinerJwt) = createIdentity()
            val catUid = seedSharedCategory(ownerId)
            val t1 = UUID.randomUUID()
            val t2 = UUID.randomUUID()
            val t3 = UUID.randomUUID()
            val batch =
                listOf(
                    taskCreateJson(t1, catUid, "One"),
                    taskCreateJson(t2, catUid, "Two"),
                    taskCreateJson(t3, catUid, "Three"),
                ).joinToString(",")
            assertThat(pushRaw(ownerJwt, pushEnvelope(batch)).first).isEqualTo(HttpStatusCode.OK)

            val emptyPull = pull(joinerJwt)
            assertThat(emptyPull.changes).isEmpty()
            assertThat(emptyPull.memberships).isEmpty()

            pushRaw(ownerJwt, pushEnvelope(deleteJson(t2, "TASK", baseMs + 10)))
            grantMembership(joinerId, catUid, CategoryRole.EDITOR)

            val collected = mutableListOf<String>()
            var cursor: String? = emptyPull.cursor
            var pages = 0
            do {
                val page = pull(joinerJwt, cursor = cursor, limit = 2)
                assertThat(page.memberships).hasSize(1)
                page.changes.forEach { collected += "${it.entityType}:${it.uid}:${it.deleted}" }
                cursor = page.cursor
                pages++
            } while (page.hasMore)

            assertThat(pages).isAtLeast(2)
            assertThat(collected).containsExactly(
                "CATEGORY:$catUid:false",
                "TASK:$t1:false",
                "TASK:$t3:false",
                "TASK:$t2:true",
            )
        }

    @Test
    fun `uncommitted concurrent transaction never causes skipped writes on pull`() =
        testApplication {
            application { module(testDeps()) }
            val (ownerId, ownerJwt) = createIdentity()
            val catUid = seedSharedCategory(ownerId)
            val initialPull = pull(ownerJwt)
            val taskInT1 = UUID.randomUUID()
            val taskInT2 = UUID.randomUUID()

            val migratorConfig = PostgresTestHarness.migratorConfig(postgres)
            HikariDataSourceFactory.createMigratorDataSource(migratorConfig).use { ds ->
                ds.connection.use { tx1 ->
                    tx1.autoCommit = false
                    insertUncommittedTask(tx1, taskInT1, catUid)

                    val (t2Status, _) = pushRaw(ownerJwt, pushEnvelope(taskCreateJson(taskInT2, catUid, "T2")))
                    assertThat(t2Status).isEqualTo(HttpStatusCode.OK)

                    val midPull = pull(ownerJwt, cursor = initialPull.cursor)
                    assertThat(midPull.changes.map { it.uid }).doesNotContain(taskInT1.toString())

                    tx1.commit()
                    val finalPull = pull(ownerJwt, cursor = midPull.cursor)
                    assertThat(finalPull.changes.map { it.uid })
                        .containsAtLeast(taskInT1.toString(), taskInT2.toString())
                }
            }
        }

    @Test
    fun `idempotent replay, payload mismatch 409, and concurrent duplicate retries behave atomically`() =
        testApplication {
            application { module(testDeps()) }
            val (ownerId, ownerJwt) = createIdentity()
            val catUid = seedSharedCategory(ownerId)
            val taskUid = UUID.randomUUID()
            val key = UUID.randomUUID()
            val body = pushEnvelope(taskCreateJson(taskUid, catUid, "Milk"), idempotencyKey = key)

            val results =
                coroutineScope {
                    listOf(async { pushRaw(ownerJwt, body) }, async { pushRaw(ownerJwt, body) }).awaitAll()
                }
            assertThat(results.map { it.first }).containsExactly(HttpStatusCode.OK, HttpStatusCode.OK)
            val first = json.decodeFromString(SyncPushResponseDto.serializer(), results[0].second)
            val second = json.decodeFromString(SyncPushResponseDto.serializer(), results[1].second)
            assertThat(first.results.single().status).isEqualTo(SyncPushOutcome.APPLIED)
            assertThat(
                first.results
                    .single()
                    .record
                    ?.version,
            ).isEqualTo(1L)
            assertThat(second).isEqualTo(first)

            val mismatch = pushEnvelope(taskCreateJson(taskUid, catUid, "Bread"), idempotencyKey = key)
            val (conflictStatus, conflictText) = pushRaw(ownerJwt, mismatch)
            assertThat(conflictStatus).isEqualTo(HttpStatusCode.Conflict)
            assertThat(json.decodeFromString(ProblemDetails.serializer(), conflictText).code)
                .isEqualTo(ErrorCode.CONFLICT)
        }

    @Test
    fun `stale cursor returns 410 on incremental pull and push, bypassed by fullResync`() =
        testApplication {
            application { module(testDeps()) }
            val (ownerId, ownerJwt) = createIdentity()
            val catUid = seedSharedCategory(ownerId)
            val expiredCursor =
                cursorCodec.encode(
                    SyncCursorPayload(
                        baseTxid = "0",
                        baseSeq = 0L,
                        issuedAtMs = (baseTime - 181.days).toEpochMilliseconds(),
                    ),
                )

            val pullRes =
                client.get("/v1/sync/pull?cursor=$expiredCursor") {
                    header(HttpHeaders.Authorization, ownerJwt)
                }
            assertThat(pullRes.status).isEqualTo(HttpStatusCode.Gone)
            assertThat(json.decodeFromString(ProblemDetails.serializer(), pullRes.bodyAsText()).code)
                .isEqualTo(ErrorCode.SYNC_CURSOR_EXPIRED)

            val taskUid = UUID.randomUUID()
            val pushBody = pushEnvelope(taskCreateJson(taskUid, catUid, "Blocked"), cursor = expiredCursor)
            val (pushStatus, pushText) = pushRaw(ownerJwt, pushBody)
            assertThat(pushStatus).isEqualTo(HttpStatusCode.Gone)
            assertThat(json.decodeFromString(ProblemDetails.serializer(), pushText).code)
                .isEqualTo(ErrorCode.SYNC_CURSOR_EXPIRED)

            val snapshot = pull(ownerJwt, cursor = expiredCursor, fullResync = true)
            assertThat(snapshot.changes.map { it.uid }).containsExactly(catUid.toString())
        }

    @Test
    fun `disjoint merge, UUIDv5 baseVersion 0 spawn, and safe push cursor`() =
        testApplication {
            application { module(testDeps()) }
            val (ownerId, jwtA) = createIdentity()
            val jwtB = createAdditionalDeviceJwt(ownerId)
            val catUid = seedSharedCategory(ownerId)
            val taskUid = UUID.randomUUID()
            val cursorBeforeB = pull(jwtA).cursor

            val (_, createBText) =
                pushRaw(jwtB, pushEnvelope(taskCreateJson(taskUid, catUid, "Spawned"), cursor = cursorBeforeB))
            val createB = json.decodeFromString(SyncPushResponseDto.serializer(), createBText)
            assertThat(createB.results.single().status).isEqualTo(SyncPushOutcome.APPLIED)

            val spawnABody =
                pushEnvelope(
                    taskCreateJson(taskUid, catUid, "Spawned A", clientUpdatedAt = baseMs + 1000),
                    cursor = cursorBeforeB,
                )
            val spawnA = json.decodeFromString(SyncPushResponseDto.serializer(), pushRaw(jwtA, spawnABody).second)
            assertThat(spawnA.results.single().status).isEqualTo(SyncPushOutcome.MERGED)
            assertThat(spawnA.cursor).isEqualTo(cursorBeforeB)
            assertThat(
                spawnA.results
                    .single()
                    .record
                    ?.version,
            ).isEqualTo(2L)

            val descPatch =
                """{"uid":"$taskUid","entityType":"TASK","operation":"UPSERT","baseVersion":2,""" +
                    """"clientUpdatedAt":${baseMs + 2000},"patch":{"description":"Desc A"}}"""
            pushRaw(jwtA, pushEnvelope(descPatch))

            val rankPatch =
                """{"uid":"$taskUid","entityType":"TASK","operation":"UPSERT","baseVersion":2,""" +
                    """"clientUpdatedAt":${baseMs + 2000},"patch":{"rank":"a1"}}"""
            val merged =
                json
                    .decodeFromString(SyncPushResponseDto.serializer(), pushRaw(jwtB, pushEnvelope(rankPatch)).second)
                    .results
                    .single()
            assertThat(merged.status).isEqualTo(SyncPushOutcome.MERGED)
            assertThat(
                merged.record
                    ?.payload
                    ?.get("description")
                    ?.jsonPrimitive
                    ?.content,
            ).isEqualTo("Desc A")
            assertThat(
                merged.record
                    ?.payload
                    ?.get("rank")
                    ?.jsonPrimitive
                    ?.content,
            ).isEqualTo("a1")
        }

    @Test
    fun `delete wins, section unsectioning, parent cascade, and cross-category scope removal`() =
        testApplication {
            application { module(testDeps()) }
            val (ownerId, ownerJwt) = createIdentity()
            val (sourceId, sourceJwt) = createIdentity()
            val catA = seedSharedCategory(ownerId, name = "A")
            val catB = seedSharedCategory(ownerId, name = "B")
            grantMembership(sourceId, catA, CategoryRole.VIEWER)
            val secUid = UUID.randomUUID()
            val parentUid = UUID.randomUUID()
            val childUid = UUID.randomUUID()
            val refTaskUid = UUID.randomUUID()
            val movingUid = UUID.randomUUID()
            pushCascadeSetup(ownerJwt, catA, secUid, parentUid, childUid, refTaskUid, movingUid)
            val sourceBase = pull(sourceJwt)
            val ownerBase = pull(ownerJwt)
            pushRaw(ownerJwt, pushEnvelope(deleteJson(secUid, "TASK_SECTION", baseMs + 50)))
            val staleSec =
                """{"uid":"$secUid","entityType":"TASK_SECTION","operation":"UPSERT","baseVersion":1,""" +
                    """"clientUpdatedAt":${baseMs + 9999},"patch":{"name":"Revive"}}"""
            val staleRes =
                json.decodeFromString(
                    SyncPushResponseDto.serializer(),
                    pushRaw(ownerJwt, pushEnvelope(staleSec)).second,
                )
            assertThat(staleRes.results.single().status).isEqualTo(SyncPushOutcome.TOMBSTONED)
            pushRaw(ownerJwt, pushEnvelope(deleteJson(parentUid, "TASK", baseMs + 100)))
            val movePatch =
                """{"uid":"$movingUid","entityType":"TASK","operation":"UPSERT","baseVersion":1,""" +
                    """"clientUpdatedAt":${baseMs + 150},"patch":{"categoryUid":"$catB","sectionUid":null}}"""
            pushRaw(ownerJwt, pushEnvelope(movePatch))
            val sourceDelta = pull(sourceJwt, cursor = sourceBase.cursor)
            assertThat(sourceDelta.changes.filter { it.deleted }.map { it.uid })
                .containsAtLeast(secUid.toString(), parentUid.toString(), childUid.toString(), movingUid.toString())
            val refTask = sourceDelta.changes.single { it.uid == refTaskUid.toString() }
            assertThat(refTask.payload?.containsKey("nextInstanceUid")).isFalse()
            val ownerMoving =
                pull(ownerJwt, cursor = ownerBase.cursor)
                    .changes
                    .filter { it.uid == movingUid.toString() }
            assertThat(ownerMoving).hasSize(1)
            assertThat(ownerMoving.single().deleted).isFalse()
            assertThat(
                ownerMoving
                    .single()
                    .payload
                    ?.get("categoryUid")
                    ?.jsonPrimitive
                    ?.content,
            ).isEqualTo(catB.toString())
        }

    private suspend fun ApplicationTestBuilder.pushCascadeSetup(
        ownerJwt: String,
        catA: UUID,
        secUid: UUID,
        parentUid: UUID,
        childUid: UUID,
        refTaskUid: UUID,
        movingUid: UUID,
    ) {
        val secCreate =
            """{"uid":"$secUid","entityType":"TASK_SECTION","operation":"UPSERT","baseVersion":0,""" +
                """"clientUpdatedAt":$baseMs,"patch":{"categoryUid":"$catA","name":"S1","rank":"a0"}}"""
        val setupBatch =
            listOf(
                secCreate,
                taskCreateJson(parentUid, catA, "Parent", sectionUid = secUid),
                taskCreateJson(childUid, catA, "Child", sectionUid = secUid, parentTaskUid = parentUid),
                taskCreateJson(refTaskUid, catA, "Ref", nextInstanceUid = parentUid),
                taskCreateJson(movingUid, catA, "Move"),
            ).joinToString(",")
        pushRaw(ownerJwt, pushEnvelope(setupBatch))
    }

    @Test
    fun `boundary enforcement, roles, and viewer rejection apply per item`() =
        testApplication {
            application { module(testDeps()) }
            val (ownerId, _) = createIdentity()
            val (editorId, editorJwt) = createIdentity()
            val (viewerId, viewerJwt) = createIdentity()
            val (_, outsiderJwt) = createIdentity()
            val catUid = seedSharedCategory(ownerId)
            grantMembership(editorId, catUid, CategoryRole.EDITOR)
            grantMembership(viewerId, catUid, CategoryRole.VIEWER)

            val validTaskUid = UUID.randomUUID()
            val mutations =
                listOf(
                    """{"uid":"${UUID.randomUUID()}","entityType":"HABIT","operation":"UPSERT",""" +
                        """"baseVersion":0,"clientUpdatedAt":$baseMs,"patch":{"title":"Run"}}""",
                    """{"uid":"${SyncConstants.INBOX_CATEGORY_UID}","entityType":"CATEGORY","operation":"UPSERT",""" +
                        """"baseVersion":0,"clientUpdatedAt":$baseMs,"patch":{"name":"Inbox"}}""",
                    """{"uid":"$catUid","entityType":"CATEGORY","operation":"UPSERT",""" +
                        """"baseVersion":1,"clientUpdatedAt":$baseMs,"patch":{"name":"Rename"}}""",
                    """{"uid":"${UUID.randomUUID()}","entityType":"CATEGORY","operation":"UPSERT",""" +
                        """"baseVersion":0,"clientUpdatedAt":$baseMs,"patch":{"name":"Unshared"}}""",
                    taskCreateJson(validTaskUid, catUid, "Valid"),
                ).joinToString(",")
            val batch =
                json.decodeFromString(
                    SyncPushResponseDto.serializer(),
                    pushRaw(editorJwt, pushEnvelope(mutations)).second,
                )
            assertThat(batch.results.map { it.error?.code })
                .containsExactly(
                    ErrorCode.VALIDATION_FAILED,
                    ErrorCode.INBOX_NOT_SHAREABLE,
                    ErrorCode.FORBIDDEN,
                    ErrorCode.FORBIDDEN,
                    null,
                ).inOrder()
            assertThat(batch.results[4].status).isEqualTo(SyncPushOutcome.APPLIED)

            val viewerBody = pushEnvelope(taskCreateJson(UUID.randomUUID(), catUid, "Viewer"))
            val viewerRes =
                json.decodeFromString(SyncPushResponseDto.serializer(), pushRaw(viewerJwt, viewerBody).second)
            assertThat(
                viewerRes.results
                    .single()
                    .error
                    ?.code,
            ).isEqualTo(ErrorCode.FORBIDDEN)

            val outsiderBody = pushEnvelope(taskCreateJson(UUID.randomUUID(), catUid, "Outsider"))
            val outsiderRes =
                json.decodeFromString(SyncPushResponseDto.serializer(), pushRaw(outsiderJwt, outsiderBody).second)
            assertThat(
                outsiderRes.results
                    .single()
                    .error
                    ?.code,
            ).isEqualTo(ErrorCode.FORBIDDEN)
            assertThat(pull(outsiderJwt).changes).isEmpty()
        }

    @Test
    fun `owner category delete cascades tombstones and purge advances watermark`() =
        testApplication {
            application { module(testDeps()) }
            val (ownerId, ownerJwt) = createIdentity()
            val (viewerId, viewerJwt) = createIdentity()
            val catUid = seedSharedCategory(ownerId)
            grantMembership(viewerId, catUid, CategoryRole.VIEWER)
            val taskUid = UUID.randomUUID()
            pushRaw(ownerJwt, pushEnvelope(taskCreateJson(taskUid, catUid, "Child")))
            val viewerBaseline = pull(viewerJwt)

            val delRes =
                json.decodeFromString(
                    SyncPushResponseDto.serializer(),
                    pushRaw(ownerJwt, pushEnvelope(deleteJson(catUid, "CATEGORY", baseMs + 500))).second,
                )
            assertThat(delRes.results.single().status).isEqualTo(SyncPushOutcome.TOMBSTONED)

            val viewerDelta = pull(viewerJwt, cursor = viewerBaseline.cursor)
            assertThat(viewerDelta.changes.filter { it.deleted }.map { it.uid })
                .containsExactly(catUid.toString(), taskUid.toString())

            val migratorConfig = PostgresTestHarness.migratorConfig(postgres)
            HikariDataSourceFactory.createMigratorDataSource(migratorConfig).use { ds ->
                val purgeResult = SyncPurgeMaintenance.purgeExpired(ds, baseTime + 181.days)
                assertThat(purgeResult.tombstonesDeleted).isAtLeast(2)
                assertThat(purgeResult.idempotencyKeysDeleted).isAtLeast(1)
                assertThat(purgeResult.advancedMinValidTxid).isNotNull()
            }
            val oldWatermarkCursor =
                cursorCodec.encode(SyncCursorPayload(baseTxid = "0", baseSeq = 0L, issuedAtMs = baseMs))
            val afterPurge =
                client.get("/v1/sync/pull?cursor=$oldWatermarkCursor") {
                    header(HttpHeaders.Authorization, viewerJwt)
                }
            assertThat(afterPurge.status).isEqualTo(HttpStatusCode.Gone)
        }
}
