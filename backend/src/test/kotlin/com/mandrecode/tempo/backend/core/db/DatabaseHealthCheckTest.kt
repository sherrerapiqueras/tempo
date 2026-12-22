package com.mandrecode.tempo.backend.core.db

import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.sql.SQLException

class DatabaseHealthCheckTest {
    @Test
    fun `isReady reflects DatabaseClient health status`() =
        runTest {
            val client = mockk<DatabaseClient>()
            val healthCheck = DatabaseHealthCheck(client)

            coEvery { client.isHealthy() } returns true
            assertThat(healthCheck.isReady()).isTrue()

            coEvery { client.isHealthy() } returns false
            assertThat(healthCheck.isReady()).isFalse()
        }

    @Test
    fun `isReady returns false on SQLException or IllegalStateException`() =
        runTest {
            val client = mockk<DatabaseClient>()
            val healthCheck = DatabaseHealthCheck(client)

            coEvery { client.isHealthy() } throws SQLException("connection refused")
            assertThat(healthCheck.isReady()).isFalse()

            coEvery { client.isHealthy() } throws IllegalStateException("pool closed")
            assertThat(healthCheck.isReady()).isFalse()
        }

    @Test
    fun `isReady propagates CancellationException`() =
        runTest {
            val client = mockk<DatabaseClient>()
            val healthCheck = DatabaseHealthCheck(client)

            coEvery { client.isHealthy() } throws CancellationException("cancelled")

            assertThrows<CancellationException> {
                healthCheck.isReady()
            }
        }
}
