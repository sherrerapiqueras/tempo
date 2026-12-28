package com.mandrecode.tempo.backend.core.db

import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.core.VarCharColumnType
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID

private const val SET_ACCOUNT_CONTEXT_SQL = "SELECT set_config('app.current_account_id', ?, true)"
private const val HEALTH_CHECK_SQL = "SELECT 1"

/**
 * Transaction scope guaranteed to have `app.current_account_id` bound locally (`is_local = true`)
 * to [accountId] for the lifetime of the PostgreSQL transaction.
 */
class AccountTransactionScope internal constructor(
    val accountId: UUID,
    val transaction: JdbcTransaction,
) {
    /**
     * Temporarily switches the transaction-local `app.current_account_id` binding to [newAccountId]
     * inside this same PostgreSQL transaction (for post-merge updates on a re-homed device or
     * target-account reads), then restores [accountId] on success.
     *
     * On failure, PostgreSQL rolls back the entire transaction and `is_local = true` discards the
     * setting automatically.
     */
    internal fun <T> withAccountContext(
        newAccountId: UUID,
        block: (AccountTransactionScope) -> T,
    ): T {
        setLocalAccountContext(transaction, newAccountId.toString())
        val result = block(AccountTransactionScope(accountId = newAccountId, transaction = transaction))
        setLocalAccountContext(transaction, accountId.toString())
        return result
    }
}

/**
 * Explicit unauthenticated transaction scope with `app.current_account_id` cleared.
 *
 * Restricted to unauthenticated infrastructure flows such as health checks (`SELECT 1`) and
 * creating a brand-new anonymous account.
 */
class SystemTransactionScope internal constructor(
    val transaction: JdbcTransaction,
) {
    /**
     * Binds `app.current_account_id` locally for a freshly minted account inside a system
     * transaction, executes [block], and clears the context on the success path so subsequent
     * queries in the same transaction observe no tenant context.
     *
     * On failure, PostgreSQL aborts the transaction and `is_local = true` discards the setting
     * automatically on rollback.
     */
    internal fun <T> withNewAccountContext(
        accountId: UUID,
        block: () -> T,
    ): T {
        setLocalAccountContext(transaction, accountId.toString())
        val result = block()
        setLocalAccountContext(transaction, "")
        return result
    }
}

/**
 * Typed PostgreSQL transaction runner enforcing structural multi-tenancy via transaction-local
 * PostgreSQL Row-Level Security (`set_config('app.current_account_id', ?, true)`).
 */
interface DatabaseClient : AutoCloseable {
    /**
     * Executes [block] inside a PostgreSQL transaction scoped to [accountId].
     *
     * Uses `set_config(..., is_local = true)` so tenant state is automatically cleared at
     * transaction end and is 100% safe with Neon PgBouncer transaction pooling.
     */
    suspend fun <T> inAccountTransaction(
        accountId: UUID,
        block: AccountTransactionScope.() -> T,
    ): T

    /**
     * Executes [block] inside a PostgreSQL transaction scoped to [accountId], optionally using
     * consistent read-only snapshot semantics (`REPEATABLE READ`, `READ ONLY` on PostgreSQL) so
     * multi-query reads such as account exports observe a single point-in-time state.
     */
    suspend fun <T> inAccountTransaction(
        accountId: UUID,
        readOnlySnapshot: Boolean,
        block: AccountTransactionScope.() -> T,
    ): T = inAccountTransaction(accountId, block)

    /**
     * Executes [block] inside an explicit unauthenticated transaction with no active account
     * context (`app.current_account_id` cleared).
     */
    suspend fun <T> inSystemTransaction(block: SystemTransactionScope.() -> T): T

    /**
     * Executes a lightweight `SELECT 1` connectivity check against PostgreSQL.
     */
    suspend fun isHealthy(): Boolean
}

/**
 * HikariCP + Exposed JDBC implementation of [DatabaseClient].
 *
 * Dispatches blocking JDBC transactions onto [ioDispatcher] (`Dispatchers.IO` by default) so the
 * Ktor Netty event loop is never blocked and coroutine deadlocks under row locks are prevented.
 */
class PostgresDatabaseClient(
    private val dataSource: HikariDataSource,
    private val database: Database = Database.connect(dataSource),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : DatabaseClient {
    private val logger = LoggerFactory.getLogger(PostgresDatabaseClient::class.java)

    override suspend fun <T> inAccountTransaction(
        accountId: UUID,
        block: AccountTransactionScope.() -> T,
    ): T =
        withContext(ioDispatcher) {
            transaction(database) {
                setLocalAccountContext(this, accountId.toString())
                AccountTransactionScope(accountId = accountId, transaction = this).block()
            }
        }

    override suspend fun <T> inAccountTransaction(
        accountId: UUID,
        readOnlySnapshot: Boolean,
        block: AccountTransactionScope.() -> T,
    ): T =
        if (!readOnlySnapshot) {
            inAccountTransaction(accountId, block)
        } else {
            withContext(ioDispatcher) {
                transaction(
                    transactionIsolation = Connection.TRANSACTION_REPEATABLE_READ,
                    readOnly = true,
                    db = database,
                ) {
                    setLocalAccountContext(this, accountId.toString())
                    AccountTransactionScope(accountId = accountId, transaction = this).block()
                }
            }
        }

    override suspend fun <T> inSystemTransaction(block: SystemTransactionScope.() -> T): T =
        withContext(ioDispatcher) {
            transaction(database) {
                setLocalAccountContext(this, "")
                SystemTransactionScope(transaction = this).block()
            }
        }

    override suspend fun isHealthy(): Boolean =
        try {
            withContext(ioDispatcher) {
                dataSource.connection.use { connection ->
                    connection.createStatement().use { statement ->
                        statement.executeQuery(HEALTH_CHECK_SQL).use { rs ->
                            rs.next() && rs.getInt(1) == 1
                        }
                    }
                }
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: SQLException) {
            logger.warn("PostgreSQL readiness check failed with SQLState={}", ex.sqlState)
            false
        } catch (ex: IllegalStateException) {
            logger.warn("PostgreSQL readiness check failed: {}", ex.message)
            false
        }

    override fun close() {
        dataSource.close()
    }
}

private fun setLocalAccountContext(
    tx: JdbcTransaction,
    value: String,
) {
    tx.exec(
        stmt = SET_ACCOUNT_CONTEXT_SQL,
        args = listOf(VarCharColumnType() to value),
        explicitStatementType = StatementType.SELECT,
    ) { rs ->
        rs.next()
    }
}
