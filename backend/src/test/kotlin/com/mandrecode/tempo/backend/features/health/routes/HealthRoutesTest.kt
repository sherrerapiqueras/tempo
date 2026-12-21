package com.mandrecode.tempo.backend.features.health.routes

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.features.health.dto.HealthResponse
import com.mandrecode.tempo.backend.module
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Test

class HealthRoutesTest {
    private val dependencies = AppDependencies.default()

    @Test
    fun `GET health live returns 200 OK with serialized JSON status`() =
        testApplication {
            application {
                module(dependencies)
            }

            val response = client.get("/health/live")

            assertThat(response.status).isEqualTo(HttpStatusCode.OK)
            assertThat(response.contentType()?.withoutParameters()).isEqualTo(ContentType.Application.Json)

            val payload = dependencies.json.decodeFromString<HealthResponse>(response.bodyAsText())
            assertThat(payload).isEqualTo(HealthResponse(status = "ok"))
        }

    @Test
    fun `GET unknown route returns 404 Not Found`() =
        testApplication {
            application {
                module(dependencies)
            }

            val response = client.get("/does-not-exist")

            assertThat(response.status).isEqualTo(HttpStatusCode.NotFound)
        }
}
