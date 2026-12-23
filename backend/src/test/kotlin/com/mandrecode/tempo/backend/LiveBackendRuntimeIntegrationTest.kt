package com.mandrecode.tempo.backend

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.core.db.DatabaseConfig
import com.mandrecode.tempo.backend.core.db.DatabaseEnvironment
import com.mandrecode.tempo.backend.core.db.PostgresTestHarness
import com.mandrecode.tempo.backend.core.db.TEST_APP_PASSWORD
import com.mandrecode.tempo.backend.core.db.TEST_APP_USER
import com.mandrecode.tempo.backend.core.observability.LogFormatEncoder
import com.mandrecode.tempo.backend.features.accounts.dto.AuthTokensResponse
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer

@Tag("integration")
@Testcontainers
class LiveBackendRuntimeIntegrationTest {
    @Container
    private val postgres: PostgreSQLContainer = PostgresTestHarness.createContainer()

    private var previousLogFormat: String? = null

    @BeforeEach
    fun saveLogFormat() {
        previousLogFormat = System.getProperty(LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT)
    }

    @AfterEach
    fun restoreLogFormat() {
        val saved = previousLogFormat
        if (saved == null) {
            System.clearProperty(LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT)
        } else {
            System.setProperty(LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT, saved)
        }
    }

    @Test
    fun `live runtime serves ready health check and creates anonymous account via PostgreSQL`() =
        testApplication {
            PostgresTestHarness.provisionRestrictedAppRole(postgres)

            val runtime =
                LiveBackendRuntime.create(
                    env =
                        mapOf(
                            DatabaseEnvironment.ENV_KEY to "local",
                            DatabaseConfig.DATABASE_URL_ENV to postgres.jdbcUrl,
                            DatabaseConfig.DATABASE_APP_USER_ENV to TEST_APP_USER,
                            DatabaseConfig.DATABASE_APP_PASSWORD_ENV to TEST_APP_PASSWORD,
                            DatabaseConfig.DATABASE_MIGRATOR_URL_ENV to postgres.jdbcUrl,
                            DatabaseConfig.DATABASE_MIGRATOR_USER_ENV to postgres.username,
                            DatabaseConfig.DATABASE_MIGRATOR_PASSWORD_ENV to postgres.password,
                            DatabaseConfig.DATABASE_SEED_LOCAL_DATA_ENV to "false",
                        ),
                )

            try {
                assertThat(runtime.dependencies.accountAuthService).isNotNull()
                assertThat(runtime.dependencies.accountLinkingService).isNotNull()
                assertThat(runtime.dependencies.accountLifecycleService).isNotNull()
                assertThat(runtime.databaseResources.migrationSummary).isNotNull()

                application { module(runtime.dependencies) }

                val readyResponse = client.get("/health/ready")
                assertThat(readyResponse.status).isEqualTo(HttpStatusCode.OK)

                val createResponse = client.post("/v1/accounts")
                assertThat(createResponse.status).isEqualTo(HttpStatusCode.Created)
                val tokens =
                    runtime.dependencies.json.decodeFromString<AuthTokensResponse>(
                        createResponse.bodyAsText(),
                    )
                assertThat(tokens.accountId).isNotEmpty()
                assertThat(tokens.deviceId).isNotEmpty()
                assertThat(tokens.accessToken).isNotEmpty()
                assertThat(tokens.refreshToken).isNotEmpty()
            } finally {
                runtime.close()
                // Verify idempotent close after pool shutdown.
                runtime.close()
            }
        }
}
