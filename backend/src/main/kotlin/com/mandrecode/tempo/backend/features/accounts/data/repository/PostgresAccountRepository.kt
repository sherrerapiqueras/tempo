package com.mandrecode.tempo.backend.features.accounts.data.repository

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.features.accounts.data.table.AccountsTable
import com.mandrecode.tempo.backend.features.accounts.data.table.DevicesTable
import com.mandrecode.tempo.backend.features.accounts.domain.model.Account
import com.mandrecode.tempo.backend.features.accounts.domain.model.Device
import com.mandrecode.tempo.backend.features.accounts.domain.repository.AccountRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.CreatedAccountWithDevice
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID
import kotlin.time.Instant

/**
 * PostgreSQL + Exposed implementation of [AccountRepository].
 *
 * All reads and deletes run inside [DatabaseClient.inAccountTransaction] so PostgreSQL RLS
 * enforces tenant isolation structurally. Account creation runs inside
 * [DatabaseClient.inSystemTransaction] with a scoped transaction-local context for the newly
 * minted UUID.
 */
class PostgresAccountRepository(
    private val databaseClient: DatabaseClient,
) : AccountRepository {
    override suspend fun create(
        id: UUID,
        now: Instant,
    ): Account =
        databaseClient.inSystemTransaction {
            withNewAccountContext(id) {
                AccountsTable.insert { row ->
                    row[AccountsTable.id] = id
                    row[createdAt] = now
                    row[updatedAt] = now
                }
                AccountsTable
                    .selectAll()
                    .where { AccountsTable.id eq id }
                    .single()
                    .toAccount()
            }
        }

    override suspend fun createWithInitialDevice(
        accountId: UUID,
        deviceId: UUID,
        refreshTokenHash: String,
        now: Instant,
    ): CreatedAccountWithDevice {
        require(refreshTokenHash.isNotBlank()) {
            "Device refreshTokenHash must not be blank"
        }
        return databaseClient.inSystemTransaction {
            withNewAccountContext(accountId) {
                AccountsTable.insert { row ->
                    row[id] = accountId
                    row[createdAt] = now
                    row[updatedAt] = now
                }
                DevicesTable.insert { row ->
                    row[id] = deviceId
                    row[DevicesTable.accountId] = accountId
                    row[DevicesTable.refreshTokenHash] = refreshTokenHash
                    row[lastSeenAt] = now
                    row[createdAt] = now
                    row[updatedAt] = now
                }
                val account =
                    AccountsTable
                        .selectAll()
                        .where { AccountsTable.id eq accountId }
                        .single()
                        .toAccount()
                val device =
                    DevicesTable
                        .selectAll()
                        .where { (DevicesTable.accountId eq accountId) and (DevicesTable.id eq deviceId) }
                        .single()
                        .toDevice()
                CreatedAccountWithDevice(account = account, device = device)
            }
        }
    }

    override suspend fun findById(accountId: UUID): Account? =
        databaseClient.inAccountTransaction(accountId) {
            selectAccount(accountId)
        }

    override fun findById(scope: AccountTransactionScope): Account? = selectAccount(scope.accountId)

    override suspend fun delete(accountId: UUID): Boolean = deleteWithCleanup(accountId) {}

    override suspend fun deleteWithCleanup(
        accountId: UUID,
        cleanup: (AccountTransactionScope) -> Unit,
    ): Boolean =
        databaseClient.inAccountTransaction(accountId) {
            cleanup(this)
            AccountsTable.deleteWhere { AccountsTable.id eq accountId } > 0
        }

    private fun selectAccount(accountId: UUID): Account? =
        AccountsTable
            .selectAll()
            .where { AccountsTable.id eq accountId }
            .singleOrNull()
            ?.toAccount()

    private fun ResultRow.toAccount(): Account =
        Account(
            id = this[AccountsTable.id],
            createdAt = this[AccountsTable.createdAt],
            updatedAt = this[AccountsTable.updatedAt],
        )
}
