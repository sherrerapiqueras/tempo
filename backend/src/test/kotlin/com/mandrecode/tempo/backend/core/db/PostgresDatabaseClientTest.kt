package com.mandrecode.tempo.backend.core.db

import com.google.common.truth.Truth.assertThat
import com.zaxxer.hikari.HikariDataSource
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.jdbc.Database
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Statement

class PostgresDatabaseClientTest {
    @Test
    fun `isHealthy executes SELECT 1 directly without set_config transaction`() =
        runTest {
            val rs = mockk<ResultSet>(relaxed = true)
            every { rs.next() } returns true
            every { rs.getInt(1) } returns 1
            val statement = mockk<Statement>(relaxed = true)
            every { statement.executeQuery("SELECT 1") } returns rs
            val connection = mockk<Connection>(relaxed = true)
            every { connection.createStatement() } returns statement
            val dataSource = mockk<HikariDataSource>(relaxed = true)
            every { dataSource.connection } returns connection

            val client = PostgresDatabaseClient(dataSource = dataSource, database = mockk<Database>(relaxed = true))

            assertThat(client.isHealthy()).isTrue()
            verify(exactly = 1) { statement.executeQuery("SELECT 1") }
            verify(exactly = 0) { connection.autoCommit = false }
            verify(exactly = 0) { connection.commit() }
            verify(exactly = 0) { statement.executeQuery(match { it.contains("set_config") }) }
            verify(exactly = 1) { rs.close() }
            verify(exactly = 1) { statement.close() }
            verify(exactly = 1) { connection.close() }
        }

    @Test
    fun `isHealthy returns false when SELECT 1 yields no row or unexpected value`() =
        runTest {
            val emptyRs = mockk<ResultSet>(relaxed = true)
            every { emptyRs.next() } returns false
            val wrongRs = mockk<ResultSet>(relaxed = true)
            every { wrongRs.next() } returns true
            every { wrongRs.getInt(1) } returns 2
            val statement = mockk<Statement>(relaxed = true)
            every { statement.executeQuery("SELECT 1") } returnsMany listOf(emptyRs, wrongRs)
            val connection = mockk<Connection>(relaxed = true)
            every { connection.createStatement() } returns statement
            val dataSource = mockk<HikariDataSource>(relaxed = true)
            every { dataSource.connection } returns connection

            val client = PostgresDatabaseClient(dataSource = dataSource, database = mockk<Database>(relaxed = true))

            assertThat(client.isHealthy()).isFalse()
            assertThat(client.isHealthy()).isFalse()
        }

    @Test
    fun `isHealthy returns false on SQLException and IllegalStateException, rethrows CancellationException`() =
        runTest {
            val dataSource = mockk<HikariDataSource>(relaxed = true)
            val client = PostgresDatabaseClient(dataSource = dataSource, database = mockk<Database>(relaxed = true))

            every { dataSource.connection } throws SQLException("down", "08006")
            assertThat(client.isHealthy()).isFalse()

            every { dataSource.connection } throws IllegalStateException("pool closed")
            assertThat(client.isHealthy()).isFalse()

            every { dataSource.connection } throws CancellationException("cancelled")
            assertThrows<CancellationException> {
                client.isHealthy()
            }
        }
}
