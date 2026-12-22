package com.mandrecode.tempo.backend.core.db

import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.sql.Connection
import java.sql.SQLException
import java.sql.Statement
import javax.sql.DataSource

class MigrationAndSeedGatingTest {
    @Test
    fun `migrateOnStartupIfLocal runs migrations only in LOCAL`() {
        var invocations = 0
        val migrator =
            DatabaseMigrator {
                invocations += 1
                MigrationSummary(migrationsExecuted = 1, targetSchemaVersion = "1")
            }
        val migrationConfig =
            MigrationConfig(
                jdbcUrl = "jdbc:postgresql://localhost:5432/tempo",
                username = "tempo_migrator",
                password = "secret",
            )

        assertThat(migrator.migrateOnStartupIfLocal(DatabaseEnvironment.TESTING, migrationConfig)).isNull()
        assertThat(migrator.migrateOnStartupIfLocal(DatabaseEnvironment.PRODUCTION, migrationConfig)).isNull()
        assertThat(invocations).isEqualTo(0)

        val localResult = migrator.migrateOnStartupIfLocal(DatabaseEnvironment.LOCAL, migrationConfig)
        assertThat(localResult).isEqualTo(MigrationSummary(migrationsExecuted = 1, targetSchemaVersion = "1"))
        assertThat(invocations).isEqualTo(1)
    }

    @Test
    fun `migrateOnStartupIfLocal throws in LOCAL when MigrationConfig is null`() {
        val migrator = DatabaseMigrator { MigrationSummary(0, null) }

        assertThrows<IllegalArgumentException> {
            migrator.migrateOnStartupIfLocal(DatabaseEnvironment.LOCAL, config = null)
        }
    }

    @Test
    fun `DevSeedLoader refuses to seed in TESTING and PRODUCTION without touching DataSource`() {
        val dataSource = mockk<DataSource>(relaxed = true)
        val loader = DevSeedLoader()

        assertThrows<IllegalStateException> {
            loader.seedForLocal(DatabaseEnvironment.TESTING, dataSource)
        }
        assertThrows<IllegalStateException> {
            loader.seedForLocal(DatabaseEnvironment.PRODUCTION, dataSource)
        }

        assertThat(loader.seedOnStartupIfLocal(DatabaseEnvironment.TESTING, true, dataSource)).isFalse()
        assertThat(loader.seedOnStartupIfLocal(DatabaseEnvironment.PRODUCTION, true, dataSource)).isFalse()
        assertThat(loader.seedOnStartupIfLocal(DatabaseEnvironment.LOCAL, false, dataSource)).isFalse()

        verify(exactly = 0) { dataSource.connection }
    }

    @Test
    fun `DevSeedLoader commits seed SQL in LOCAL and rolls back on SQLException`() {
        val loader = DevSeedLoader()
        val sql = loader.loadSeedSql()
        assertThat(sql).contains("ON CONFLICT (id) DO NOTHING")
        assertThat(sql).contains("app.current_account_id")

        val dataSource = mockk<DataSource>()
        val connection = mockk<Connection>(relaxed = true)
        val statement = mockk<Statement>(relaxed = true)
        every { dataSource.connection } returns connection
        every { connection.autoCommit } returns true
        every { connection.createStatement() } returns statement
        every { statement.execute(any<String>()) } returns false

        val seeded = loader.seedOnStartupIfLocal(DatabaseEnvironment.LOCAL, true, dataSource)
        assertThat(seeded).isTrue()
        verify(exactly = 1) { connection.autoCommit = false }
        verify(exactly = 1) { connection.commit() }
        verify(exactly = 1) { connection.autoCommit = true }

        every { statement.execute(any<String>()) } throws SQLException("boom")
        assertThrows<SQLException> {
            loader.seedForLocal(DatabaseEnvironment.LOCAL, dataSource)
        }
        verify(exactly = 1) { connection.rollback() }

        every { connection.rollback() } throws SQLException("rollback failed")
        val failure =
            assertThrows<SQLException> {
                loader.seedForLocal(DatabaseEnvironment.LOCAL, dataSource)
            }
        assertThat(failure.message).isEqualTo("boom")
        assertThat(failure.suppressed).hasLength(1)
        assertThat(failure.suppressed[0].message).isEqualTo("rollback failed")
    }
}
