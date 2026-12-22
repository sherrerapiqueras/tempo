package com.mandrecode.tempo.backend.core.observability

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.LoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.config.LogFormat
import com.mandrecode.tempo.backend.core.http.formatHttpCallLog
import com.mandrecode.tempo.backend.module
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.util.UUID

class ObservabilityTest {
    private val dependencies = AppDependencies.default()

    @Test
    fun `CorrelationId accepts safe characters up to 128 chars and rejects injection attempts`() {
        val maxLenValid = "a".repeat(CorrelationId.MAX_LENGTH)
        assertThat(CorrelationId.isValid("req-123_abc.456")).isTrue()
        assertThat(CorrelationId.isValid(maxLenValid)).isTrue()

        assertThat(CorrelationId.isValid(null)).isFalse()
        assertThat(CorrelationId.isValid("")).isFalse()
        assertThat(CorrelationId.isValid("   ")).isFalse()
        assertThat(CorrelationId.isValid("a".repeat(CorrelationId.MAX_LENGTH + 1))).isFalse()
        assertThat(CorrelationId.isValid("req\ninjected")).isFalse()
        assertThat(CorrelationId.isValid("req\rinjected")).isFalse()
        assertThat(CorrelationId.isValid("req with spaces")).isFalse()
        assertThat(CorrelationId.isValid("req\"quote")).isFalse()
        assertThat(CorrelationId.sanitizeOrNull("req;drop")).isNull()
    }

    @Test
    fun `CallId echoes valid incoming X-Request-Id header`() =
        testApplication {
            application {
                module(dependencies)
            }

            val incomingId = "client-req_2026.01"
            val response =
                client.get("/health/live") {
                    header(CorrelationId.HEADER_NAME, incomingId)
                }

            assertThat(response.status).isEqualTo(HttpStatusCode.OK)
            assertThat(response.headers[CorrelationId.HEADER_NAME]).isEqualTo(incomingId)
        }

    @Test
    fun `CallId generates UUID when X-Request-Id header is absent`() =
        testApplication {
            application {
                module(dependencies)
            }

            val response = client.get("/health/live")

            assertThat(response.status).isEqualTo(HttpStatusCode.OK)
            val generatedId = response.headers[CorrelationId.HEADER_NAME]
            assertThat(generatedId).isNotNull()
            assertThat(UUID.fromString(generatedId)).isNotNull()
        }

    @Test
    fun `CallId replaces unsafe or overlong X-Request-Id with a fresh UUID`() =
        testApplication {
            application {
                module(dependencies)
            }

            val unsafeValues =
                listOf(
                    "bad id with spaces",
                    "inject\"json",
                    "a".repeat(CorrelationId.MAX_LENGTH + 1),
                )

            for (unsafe in unsafeValues) {
                val response =
                    client.get("/health/live") {
                        header(CorrelationId.HEADER_NAME, unsafe)
                    }

                assertThat(response.status).isEqualTo(HttpStatusCode.OK)
                val effectiveId = response.headers[CorrelationId.HEADER_NAME]
                assertThat(effectiveId).isNotNull()
                assertThat(effectiveId).isNotEqualTo(unsafe)
                assertThat(UUID.fromString(effectiveId)).isNotNull()
            }
        }

    @Test
    fun `CallLogging records path, status, duration, and MDC correlationId without query strings`() =
        testApplication {
            val rootLogger = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            rootLogger.addAppender(appender)
            try {
                application {
                    module(dependencies)
                }

                val requestId = "trace-privacy-check-1"
                val response =
                    client.get("/health/live?token=top-secret-token&invite=secret-invite") {
                        header(CorrelationId.HEADER_NAME, requestId)
                    }

                assertThat(response.status).isEqualTo(HttpStatusCode.OK)
                val callLogEvent =
                    appender.list.firstOrNull { event ->
                        event.formattedMessage.contains("GET /health/live")
                    }
                assertThat(callLogEvent).isNotNull()
                val logMessage = checkNotNull(callLogEvent).formattedMessage
                assertThat(logMessage).contains("GET /health/live -> 200")
                assertThat(logMessage).contains("ms)")
                assertThat(logMessage).contains("${CorrelationId.MDC_KEY}=$requestId")
                assertThat(logMessage).doesNotContain("top-secret-token")
                assertThat(logMessage).doesNotContain("secret-invite")
                assertThat(callLogEvent.mdcPropertyMap[CorrelationId.MDC_KEY]).isEqualTo(requestId)
            } finally {
                rootLogger.detachAppender(appender)
                appender.stop()
            }
        }

    @Test
    fun `LogFormatEncoder JSON mode emits Cloud Logging fields and allowlisted correlationId only`() {
        val loggerContext = LoggerContext()
        val encoder =
            LogFormatEncoder().apply {
                context = loggerContext
                format = LogFormat.JSON.name
                start()
            }
        try {
            val logger = loggerContext.getLogger("com.mandrecode.tempo.backend.TestLogger")
            val event =
                LoggingEvent(
                    Logger.FQCN,
                    logger,
                    Level.WARN,
                    "Readiness check degraded",
                    IllegalStateException("db timeout"),
                    null,
                ).apply {
                    mdcPropertyMap =
                        mapOf(
                            CorrelationId.MDC_KEY to "corr-json-42",
                            "unlistedSensitiveMdc" to "must-not-appear",
                        )
                }

            assertThat(encoder.activeFormat).isEqualTo(LogFormat.JSON)
            assertThat(encoder.headerBytes()?.decodeToString().orEmpty()).isEmpty()
            assertThat(encoder.footerBytes()?.decodeToString().orEmpty()).isEmpty()
            val encoded = encoder.encode(event).decodeToString()
            val jsonObject = Json.parseToJsonElement(encoded).jsonObject

            assertThat(jsonObject["severity"]?.jsonPrimitive?.content).isEqualTo("WARN")
            assertThat(jsonObject["message"]?.jsonPrimitive?.content).isEqualTo("Readiness check degraded")
            assertThat(jsonObject["logger"]?.jsonPrimitive?.content)
                .isEqualTo("com.mandrecode.tempo.backend.TestLogger")
            assertThat(jsonObject[CorrelationId.MDC_KEY]?.jsonPrimitive?.content).isEqualTo("corr-json-42")
            assertThat(jsonObject["timestamp"]?.jsonPrimitive?.content).isNotEmpty()
            assertThat(jsonObject["stack_trace"]?.jsonPrimitive?.content).contains("db timeout")
            assertThat(jsonObject.containsKey("unlistedSensitiveMdc")).isFalse()
            assertThat(encoded).doesNotContain("must-not-appear")
        } finally {
            encoder.stop()
        }
    }

    @Test
    fun `LogFormatEncoder PRETTY mode renders human-readable console line with correlationId`() {
        val loggerContext = LoggerContext()
        val encoder =
            LogFormatEncoder().apply {
                context = loggerContext
                format = LogFormat.PRETTY.name
                start()
            }
        try {
            val logger = loggerContext.getLogger("com.mandrecode.tempo.backend.TestLogger")
            val event =
                LoggingEvent(
                    Logger.FQCN,
                    logger,
                    Level.INFO,
                    "Server started",
                    null,
                    null,
                ).apply {
                    mdcPropertyMap = mapOf(CorrelationId.MDC_KEY to "corr-pretty-7")
                }

            val encoded = encoder.encode(event).decodeToString()
            assertThat(encoded).contains("INFO")
            assertThat(encoded).contains("[corr-pretty-7]")
            assertThat(encoded).contains("Server started")
        } finally {
            encoder.stop()
        }
    }

    @Test
    fun `LogFormatEncoder resolveFormat honors explicit, property, LOG_FORMAT, and TEMPO_ENV defaults`() {
        assertThat(
            LogFormatEncoder.resolveFormat(
                explicitFormat = "JSON",
                systemProperty = "PRETTY",
                env = mapOf(AppConfig.ENV_LOG_FORMAT to "PRETTY"),
            ),
        ).isEqualTo(LogFormat.JSON)

        assertThat(
            LogFormatEncoder.resolveFormat(
                explicitFormat = null,
                systemProperty = "JSON",
                env = mapOf(AppConfig.ENV_LOG_FORMAT to "PRETTY"),
            ),
        ).isEqualTo(LogFormat.JSON)

        assertThat(
            LogFormatEncoder.resolveFormat(
                explicitFormat = null,
                systemProperty = null,
                env = mapOf(AppConfig.ENV_LOG_FORMAT to "JSON"),
            ),
        ).isEqualTo(LogFormat.JSON)

        assertThat(
            LogFormatEncoder.resolveFormat(
                explicitFormat = null,
                systemProperty = null,
                env = mapOf(AppConfig.ENV_TEMPO_ENV to "testing"),
            ),
        ).isEqualTo(LogFormat.JSON)

        assertThat(
            LogFormatEncoder.resolveFormat(
                explicitFormat = null,
                systemProperty = null,
                env = mapOf(AppConfig.ENV_TEMPO_ENV to "production"),
            ),
        ).isEqualTo(LogFormat.JSON)

        assertThat(
            LogFormatEncoder.resolveFormat(
                explicitFormat = null,
                systemProperty = null,
                env = mapOf(AppConfig.ENV_TEMPO_ENV to "local"),
            ),
        ).isEqualTo(LogFormat.PRETTY)

        assertThat(
            LogFormatEncoder.resolveFormat(
                explicitFormat = "UNKNOWN",
                systemProperty = null,
                env = emptyMap(),
            ),
        ).isEqualTo(LogFormat.JSON)

        assertThat(
            formatHttpCallLog(
                method = "GET",
                path = "/health/live",
                statusCode = null,
                durationMs = 12L,
                correlationId = null,
            ),
        ).isEqualTo("GET /health/live -> 0 (12ms) correlationId=none")
    }
}
