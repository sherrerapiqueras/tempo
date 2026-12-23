package com.mandrecode.tempo.backend.features.accounts.data.repository

import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.features.accounts.data.table.LinkedIdentitiesTable
import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider
import com.mandrecode.tempo.backend.features.accounts.domain.model.LinkedIdentity
import com.mandrecode.tempo.backend.features.accounts.domain.repository.LinkedIdentityRepository
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.VarCharColumnType
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID
import kotlin.time.Instant

private const val RESOLVE_ACCOUNT_SQL = "SELECT resolve_account_by_linked_identity(?, ?)"
private const val MERGE_ACCOUNT_CORE_SQL = "SELECT merge_account_core(?::uuid, ?::uuid)"

/**
 * PostgreSQL + Exposed implementation of [LinkedIdentityRepository].
 *
 * Tenant reads and writes execute inside [DatabaseClient.inAccountTransaction] under RLS.
 * Cross-account lookup and account merging delegate strictly to the narrow `SECURITY DEFINER`
 * PostgreSQL functions created by `V3__create_linked_identities.sql`.
 */
class PostgresLinkedIdentityRepository(
    private val databaseClient: DatabaseClient,
) : LinkedIdentityRepository {
    override suspend fun link(
        accountId: UUID,
        provider: IdentityProvider,
        providerSubject: String,
        id: UUID,
        now: Instant,
    ): LinkedIdentity {
        require(providerSubject.isNotBlank()) {
            "LinkedIdentity providerSubject must not be blank"
        }
        return databaseClient.inAccountTransaction(accountId) {
            LinkedIdentitiesTable.insert { row ->
                row[LinkedIdentitiesTable.id] = id
                row[LinkedIdentitiesTable.accountId] = accountId
                row[LinkedIdentitiesTable.provider] = provider.wireName
                row[LinkedIdentitiesTable.providerSubject] = providerSubject
                row[createdAt] = now
            }
            LinkedIdentitiesTable
                .selectAll()
                .where {
                    (LinkedIdentitiesTable.accountId eq accountId) and
                        (LinkedIdentitiesTable.id eq id)
                }.single()
                .toLinkedIdentity()
        }
    }

    override suspend fun listProvidersForAccount(accountId: UUID): List<IdentityProvider> =
        databaseClient.inAccountTransaction(accountId) {
            LinkedIdentitiesTable
                .selectAll()
                .where { LinkedIdentitiesTable.accountId eq accountId }
                .orderBy(LinkedIdentitiesTable.provider to SortOrder.ASC)
                .map { row ->
                    val wireName = row[LinkedIdentitiesTable.provider]
                    IdentityProvider.parse(wireName)
                        ?: error("Unknown linked identity provider persisted: $wireName")
                }
        }

    override suspend fun resolveAccountByLinkedIdentity(
        provider: IdentityProvider,
        providerSubject: String,
    ): UUID? {
        require(providerSubject.isNotBlank()) {
            "providerSubject must not be blank"
        }
        return databaseClient.inSystemTransaction {
            transaction.exec(
                stmt = RESOLVE_ACCOUNT_SQL,
                args =
                    listOf(
                        VarCharColumnType() to provider.wireName,
                        VarCharColumnType() to providerSubject,
                    ),
                explicitStatementType = StatementType.SELECT,
            ) { rs ->
                if (!rs.next()) {
                    null
                } else {
                    val value = rs.getObject(1) ?: return@exec null
                    if (value is UUID) value else UUID.fromString(value.toString())
                }
            }
        }
    }

    override suspend fun mergeAccountCore(
        sourceAccountId: UUID,
        targetAccountId: UUID,
    ) {
        require(sourceAccountId != targetAccountId) {
            "Cannot merge an account into itself"
        }
        databaseClient.inSystemTransaction {
            transaction.exec(
                stmt = MERGE_ACCOUNT_CORE_SQL,
                args =
                    listOf(
                        VarCharColumnType() to sourceAccountId.toString(),
                        VarCharColumnType() to targetAccountId.toString(),
                    ),
                explicitStatementType = StatementType.SELECT,
            ) { rs ->
                rs.next()
            }
        }
    }

    private fun ResultRow.toLinkedIdentity(): LinkedIdentity {
        val wireName = this[LinkedIdentitiesTable.provider]
        val provider =
            IdentityProvider.parse(wireName)
                ?: error("Unknown linked identity provider persisted: $wireName")
        return LinkedIdentity(
            id = this[LinkedIdentitiesTable.id],
            accountId = this[LinkedIdentitiesTable.accountId],
            provider = provider,
            providerSubject = this[LinkedIdentitiesTable.providerSubject],
            createdAt = this[LinkedIdentitiesTable.createdAt],
        )
    }
}
