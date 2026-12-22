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
import com.mandrecode.tempo.backend.core.db.DatabaseHealthCheck
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.zaxxer.hikari.HikariDataSource
import com.zaxxer.hikari.HikariPoolMXBean
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import net.logstash.logback.argument.StructuredArguments.e
import net.logstash.logback.argument.StructuredArguments.kv
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.slf4j.MDC

class BackendMetricsTest {
    @Test
    fun `recordSyncPushAccepted emits exact structured JSON fields and clamps negative counts`() {
        withMetricsHarness { metrics, appender, encoder ->
            val firstJson: JsonObject
            val clampedJson: JsonObject
            MDC.put(CorrelationId.MDC_KEY, "corr-sync-push-1")
            try {
                metrics.recordSyncPushAccepted(entityCount = 7)
                metrics.recordSyncPushAccepted(entityCount = -3)
                assertThat(appender.list).hasSize(2)
                firstJson = encodeToJson(encoder, appender.list[0])
                clampedJson = encodeToJson(encoder, appender.list[1])
            } finally {
                MDC.remove(CorrelationId.MDC_KEY)
            }

            assertThat(firstJson["severity"]?.jsonPrimitive?.content).isEqualTo("INFO")
            assertThat(firstJson["logger"]?.jsonPrimitive?.content)
                .isEqualTo(StructuredLogBackendMetrics.METRICS_LOGGER_NAME)
            assertThat(firstJson["message"]?.jsonPrimitive?.content)
                .isEqualTo("metric tempo.sync.pushes_accepted entity_count=7")
            assertThat(firstJson[CorrelationId.MDC_KEY]?.jsonPrimitive?.content).isEqualTo("corr-sync-push-1")
            assertThat(firstJson[MetricFields.EVENT_TYPE]?.jsonPrimitive?.content)
                .isEqualTo(MetricFields.EVENT_TYPE_METRIC)
            assertThat(firstJson[MetricFields.METRIC_NAME]?.jsonPrimitive?.content)
                .isEqualTo(MetricNames.SYNC_PUSHES_ACCEPTED)
            assertThat(firstJson[MetricFields.METRIC_VALUE]?.jsonPrimitive?.isString).isFalse()
            assertThat(firstJson[MetricFields.METRIC_VALUE]?.jsonPrimitive?.int).isEqualTo(1)
            assertThat(firstJson[MetricFields.ENTITY_COUNT]?.jsonPrimitive?.isString).isFalse()
            assertThat(firstJson[MetricFields.ENTITY_COUNT]?.jsonPrimitive?.int).isEqualTo(7)

            assertThat(clampedJson[MetricFields.ENTITY_COUNT]?.jsonPrimitive?.int).isEqualTo(0)
        }
    }

    @Test
    fun `recordSyncConflictResolved emits normalized label and strips PII or high-cardinality values`() {
        withMetricsHarness { metrics, appender, encoder ->
            metrics.recordSyncConflictResolved(strategy = "  LWW_Field-Merge.v1  ")
            metrics.recordSyncConflictResolved(strategy = "Buy milk for Alice")
            metrics.recordSyncConflictResolved(strategy = "550e8400-e29b-41d4-a716-446655440000")
            metrics.recordSyncConflictResolved(strategy = "user@example.com")
            metrics.recordSyncConflictResolved(strategy = "   ")
            metrics.recordSyncConflictResolved(strategy = "a".repeat(MetricLabels.MAX_LENGTH + 1))

            assertThat(appender.list).hasSize(6)

            val validJson = encodeToJson(encoder, appender.list[0])
            assertThat(validJson[MetricFields.EVENT_TYPE]?.jsonPrimitive?.content)
                .isEqualTo(MetricFields.EVENT_TYPE_METRIC)
            assertThat(validJson[MetricFields.METRIC_NAME]?.jsonPrimitive?.content)
                .isEqualTo(MetricNames.SYNC_CONFLICTS_RESOLVED)
            assertThat(validJson[MetricFields.METRIC_VALUE]?.jsonPrimitive?.int).isEqualTo(1)
            assertThat(validJson[MetricFields.STRATEGY]?.jsonPrimitive?.content).isEqualTo("lww_field-merge.v1")

            for (index in 1..5) {
                val encoded = encoder.encode(appender.list[index]).decodeToString()
                val json = Json.parseToJsonElement(encoded).jsonObject
                assertThat(json[MetricFields.STRATEGY]?.jsonPrimitive?.content).isEqualTo(MetricLabels.UNKNOWN)
                assertThat(encoded).doesNotContain("Buy milk")
                assertThat(encoded).doesNotContain("550e8400-e29b-41d4-a716-446655440000")
                assertThat(encoded).doesNotContain("user@example.com")
            }

            assertThat(MetricLabels.sanitize(null)).isEqualTo(MetricLabels.UNKNOWN)
        }
    }

    @Test
    fun `recordSyncBatchRejected emits exact structured JSON fields for ErrorCode`() {
        withMetricsHarness { metrics, appender, encoder ->
            metrics.recordSyncBatchRejected(ErrorCode.CONFLICT)
            metrics.recordSyncBatchRejected(ErrorCode.SYNC_CURSOR_EXPIRED)

            assertThat(appender.list).hasSize(2)

            val firstJson = encodeToJson(encoder, appender.list[0])
            assertThat(firstJson[MetricFields.EVENT_TYPE]?.jsonPrimitive?.content)
                .isEqualTo(MetricFields.EVENT_TYPE_METRIC)
            assertThat(firstJson[MetricFields.METRIC_NAME]?.jsonPrimitive?.content)
                .isEqualTo(MetricNames.SYNC_BATCHES_REJECTED)
            assertThat(firstJson[MetricFields.METRIC_VALUE]?.jsonPrimitive?.int).isEqualTo(1)
            assertThat(firstJson[MetricFields.ERROR_CODE]?.jsonPrimitive?.content).isEqualTo("CONFLICT")

            val secondJson = encodeToJson(encoder, appender.list[1])
            assertThat(secondJson[MetricFields.ERROR_CODE]?.jsonPrimitive?.content).isEqualTo("SYNC_CURSOR_EXPIRED")
        }
    }

    @Test
    fun `recordDbPoolSnapshot emits exact structured JSON fields with native integer values`() {
        withMetricsHarness { metrics, appender, encoder ->
            metrics.recordDbPoolSnapshot(
                DbPoolSnapshot(
                    activeConnections = 3,
                    idleConnections = 5,
                    totalConnections = 8,
                    threadsAwaitingConnection = 2,
                ),
            )

            assertThat(appender.list).hasSize(1)
            val json = encodeToJson(encoder, appender.list[0])
            assertThat(json[MetricFields.EVENT_TYPE]?.jsonPrimitive?.content)
                .isEqualTo(MetricFields.EVENT_TYPE_METRIC)
            assertThat(json[MetricFields.METRIC_NAME]?.jsonPrimitive?.content)
                .isEqualTo(MetricNames.DB_POOL_SNAPSHOT)
            assertThat(json[MetricFields.METRIC_VALUE]?.jsonPrimitive?.isString).isFalse()
            assertThat(json[MetricFields.METRIC_VALUE]?.jsonPrimitive?.int).isEqualTo(2)
            assertThat(json[MetricFields.POOL_ACTIVE]?.jsonPrimitive?.int).isEqualTo(3)
            assertThat(json[MetricFields.POOL_IDLE]?.jsonPrimitive?.int).isEqualTo(5)
            assertThat(json[MetricFields.POOL_TOTAL]?.jsonPrimitive?.int).isEqualTo(8)
            assertThat(json[MetricFields.POOL_WAITING]?.jsonPrimitive?.int).isEqualTo(2)
        }
    }

    @Test
    fun `recordDbQueryDuration emits typed duration, boolean success, and sanitized operation`() {
        withMetricsHarness { metrics, appender, encoder ->
            metrics.recordDbQueryDuration(
                operation = "sync_pull_changes",
                durationMs = 42L,
                success = true,
            )
            metrics.recordDbQueryDuration(
                operation = "SELECT * FROM tasks WHERE title='secret'",
                durationMs = -15L,
                success = false,
            )

            assertThat(appender.list).hasSize(2)

            val okJson = encodeToJson(encoder, appender.list[0])
            assertThat(okJson[MetricFields.EVENT_TYPE]?.jsonPrimitive?.content)
                .isEqualTo(MetricFields.EVENT_TYPE_METRIC)
            assertThat(okJson[MetricFields.METRIC_NAME]?.jsonPrimitive?.content)
                .isEqualTo(MetricNames.DB_QUERY_DURATION_MS)
            assertThat(okJson[MetricFields.METRIC_VALUE]?.jsonPrimitive?.isString).isFalse()
            assertThat(okJson[MetricFields.METRIC_VALUE]?.jsonPrimitive?.long).isEqualTo(42L)
            assertThat(okJson[MetricFields.OPERATION]?.jsonPrimitive?.content).isEqualTo("sync_pull_changes")
            assertThat(okJson[MetricFields.DURATION_MS]?.jsonPrimitive?.isString).isFalse()
            assertThat(okJson[MetricFields.DURATION_MS]?.jsonPrimitive?.long).isEqualTo(42L)
            assertThat(okJson[MetricFields.SUCCESS]?.jsonPrimitive?.isString).isFalse()
            assertThat(okJson[MetricFields.SUCCESS]?.jsonPrimitive?.boolean).isTrue()

            val sanitizedEncoded = encoder.encode(appender.list[1]).decodeToString()
            val sanitizedJson = Json.parseToJsonElement(sanitizedEncoded).jsonObject
            assertThat(sanitizedJson[MetricFields.OPERATION]?.jsonPrimitive?.content).isEqualTo(MetricLabels.UNKNOWN)
            assertThat(sanitizedJson[MetricFields.DURATION_MS]?.jsonPrimitive?.long).isEqualTo(0L)
            assertThat(sanitizedJson[MetricFields.METRIC_VALUE]?.jsonPrimitive?.long).isEqualTo(0L)
            assertThat(sanitizedJson[MetricFields.SUCCESS]?.jsonPrimitive?.boolean).isFalse()
            assertThat(sanitizedEncoded).doesNotContain("secret")
            assertThat(sanitizedEncoded).doesNotContain("SELECT")
        }
    }

    @Test
    fun `LogFormatEncoder JSON mode drops unlisted structured arguments and unlisted MDC keys`() {
        val loggerContext =
            LoggerContext().apply {
                mdcAdapter = MDC.getMDCAdapter()
            }
        val encoder =
            LogFormatEncoder().apply {
                context = loggerContext
                format = LogFormat.JSON.name
                start()
            }
        try {
            val logger = loggerContext.getLogger("com.mandrecode.tempo.backend.AllowlistTest")
            val event =
                LoggingEvent(
                    Logger.FQCN,
                    logger,
                    Level.INFO,
                    "metric privacy check",
                    null,
                    arrayOf<Any>(
                        "plain-non-marker-arg",
                        kv(MetricFields.EVENT_TYPE, MetricFields.EVENT_TYPE_METRIC),
                        kv(MetricFields.METRIC_NAME, MetricNames.SYNC_PUSHES_ACCEPTED),
                        kv("account_id", "acct-secret-123"),
                        kv("task_title", "Private task title"),
                        e(mapOf("token" to "jwt-top-secret")),
                    ),
                ).apply {
                    mdcPropertyMap =
                        mapOf(
                            CorrelationId.MDC_KEY to "corr-allowlist-1",
                            "authorization" to "Bearer super-secret-token",
                        )
                }

            val encoded = encoder.encode(event).decodeToString()
            val json = Json.parseToJsonElement(encoded).jsonObject

            assertThat(json[CorrelationId.MDC_KEY]?.jsonPrimitive?.content).isEqualTo("corr-allowlist-1")
            assertThat(json[MetricFields.EVENT_TYPE]?.jsonPrimitive?.content)
                .isEqualTo(MetricFields.EVENT_TYPE_METRIC)
            assertThat(json[MetricFields.METRIC_NAME]?.jsonPrimitive?.content)
                .isEqualTo(MetricNames.SYNC_PUSHES_ACCEPTED)
            assertThat(json.containsKey("account_id")).isFalse()
            assertThat(json.containsKey("task_title")).isFalse()
            assertThat(json.containsKey("token")).isFalse()
            assertThat(json.containsKey("authorization")).isFalse()
            assertThat(encoded).doesNotContain("acct-secret-123")
            assertThat(encoded).doesNotContain("Private task title")
            assertThat(encoded).doesNotContain("jwt-top-secret")
            assertThat(encoded).doesNotContain("super-secret-token")
        } finally {
            encoder.stop()
        }
    }

    @Test
    fun `DbPoolSnapshot rejects negative counts`() {
        assertThrows<IllegalArgumentException> {
            DbPoolSnapshot(
                activeConnections = -1,
                idleConnections = 0,
                totalConnections = 0,
                threadsAwaitingConnection = 0,
            )
        }
        assertThrows<IllegalArgumentException> {
            DbPoolSnapshot(
                activeConnections = 0,
                idleConnections = -1,
                totalConnections = 0,
                threadsAwaitingConnection = 0,
            )
        }
        assertThrows<IllegalArgumentException> {
            DbPoolSnapshot(
                activeConnections = 0,
                idleConnections = 0,
                totalConnections = -1,
                threadsAwaitingConnection = 0,
            )
        }
        assertThrows<IllegalArgumentException> {
            DbPoolSnapshot(
                activeConnections = 0,
                idleConnections = 0,
                totalConnections = 0,
                threadsAwaitingConnection = -1,
            )
        }
    }

    @Test
    fun `HikariPoolMetricsCollector samples mocked MXBean via HikariDataSource and records snapshot`() {
        val mxBean =
            mockk<HikariPoolMXBean> {
                every { activeConnections } returns 4
                every { idleConnections } returns 6
                every { totalConnections } returns 10
                every { threadsAwaitingConnection } returns 1
            }
        val dataSource =
            mockk<HikariDataSource> {
                every { hikariPoolMXBean } returns mxBean
            }
        val metrics = mockk<BackendMetrics>(relaxed = true)
        val collector = HikariPoolMetricsCollector(dataSource = dataSource, metrics = metrics)

        val expected =
            DbPoolSnapshot(
                activeConnections = 4,
                idleConnections = 6,
                totalConnections = 10,
                threadsAwaitingConnection = 1,
            )

        assertThat(collector.collectAndRecord()).isEqualTo(expected)
        verify(exactly = 1) { metrics.recordDbPoolSnapshot(expected) }
    }

    @Test
    fun `HikariPoolMetricsCollector clamps negative MXBean readings to zero`() {
        val mxBean =
            mockk<HikariPoolMXBean> {
                every { activeConnections } returns -1
                every { idleConnections } returns -2
                every { totalConnections } returns -3
                every { threadsAwaitingConnection } returns -4
            }
        val metrics = mockk<BackendMetrics>(relaxed = true)
        val collector = HikariPoolMetricsCollector(mxBeanProvider = { mxBean }, metrics = metrics)

        val expected =
            DbPoolSnapshot(
                activeConnections = 0,
                idleConnections = 0,
                totalConnections = 0,
                threadsAwaitingConnection = 0,
            )

        assertThat(collector.captureSnapshot()).isEqualTo(expected)
    }

    @Test
    fun `HikariPoolMetricsCollector returns null safely when MXBean is unavailable`() {
        val dataSource =
            mockk<HikariDataSource> {
                every { hikariPoolMXBean } returns null
            }
        val metrics = mockk<BackendMetrics>(relaxed = true)
        val collector = HikariPoolMetricsCollector(dataSource = dataSource, metrics = metrics)

        assertThat(collector.captureSnapshot()).isNull()
        assertThat(collector.collectAndRecord()).isNull()
        verify(exactly = 0) { metrics.recordDbPoolSnapshot(any()) }
    }

    @Test
    fun `AppDependencies defaults to StructuredLogBackendMetrics and accepts custom BackendMetrics`() {
        val defaultDeps = AppDependencies.default()
        assertThat(defaultDeps.metrics).isInstanceOf(StructuredLogBackendMetrics::class.java)

        val customMetrics = mockk<BackendMetrics>(relaxed = true)
        val customDeps = AppDependencies.default(metrics = customMetrics)
        assertThat(customDeps.metrics).isSameInstanceAs(customMetrics)

        val healthCheck = mockk<DatabaseHealthCheck>(relaxed = true)
        val dbDefaultDeps =
            AppDependencies.withDatabase(
                config = AppConfig.localDefaults(),
                databaseHealthCheck = healthCheck,
            )
        assertThat(dbDefaultDeps.metrics).isInstanceOf(StructuredLogBackendMetrics::class.java)

        val dbCustomDeps =
            AppDependencies.withDatabase(
                config = AppConfig.localDefaults(),
                databaseHealthCheck = healthCheck,
                metrics = customMetrics,
            )
        assertThat(dbCustomDeps.metrics).isSameInstanceAs(customMetrics)
    }

    private fun withMetricsHarness(
        block: (
            metrics: StructuredLogBackendMetrics,
            appender: ListAppender<ILoggingEvent>,
            encoder: LogFormatEncoder,
        ) -> Unit,
    ) {
        val loggerContext =
            LoggerContext().apply {
                mdcAdapter = MDC.getMDCAdapter()
            }
        val logger = loggerContext.getLogger(StructuredLogBackendMetrics.METRICS_LOGGER_NAME)
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        val encoder =
            LogFormatEncoder().apply {
                context = loggerContext
                format = LogFormat.JSON.name
                start()
            }
        try {
            val metrics = StructuredLogBackendMetrics(logger = logger)
            block(metrics, appender, encoder)
        } finally {
            encoder.stop()
            logger.detachAppender(appender)
            appender.stop()
        }
    }

    private fun encodeToJson(
        encoder: LogFormatEncoder,
        event: ILoggingEvent,
    ): JsonObject = Json.parseToJsonElement(encoder.encode(event).decodeToString()).jsonObject
}
