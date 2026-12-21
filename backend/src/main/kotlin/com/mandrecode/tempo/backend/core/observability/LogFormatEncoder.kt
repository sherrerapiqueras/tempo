package com.mandrecode.tempo.backend.core.observability

import ch.qos.logback.classic.encoder.PatternLayoutEncoder
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.encoder.Encoder
import ch.qos.logback.core.encoder.EncoderBase
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.config.AppEnvironment
import com.mandrecode.tempo.backend.core.config.LogFormat
import net.logstash.logback.composite.AbstractJsonProvider
import net.logstash.logback.composite.loggingevent.LogLevelJsonProvider
import net.logstash.logback.composite.loggingevent.LoggerNameJsonProvider
import net.logstash.logback.composite.loggingevent.LoggingEventFormattedTimestampJsonProvider
import net.logstash.logback.composite.loggingevent.LoggingEventJsonProviders
import net.logstash.logback.composite.loggingevent.MdcJsonProvider
import net.logstash.logback.composite.loggingevent.MessageJsonProvider
import net.logstash.logback.composite.loggingevent.StackTraceJsonProvider
import net.logstash.logback.encoder.LoggingEventCompositeJsonEncoder
import net.logstash.logback.marker.SingleFieldAppendingMarker
import tools.jackson.core.JsonGenerator

/**
 * Logback encoder that switches between human-readable console output ([LogFormat.PRETTY]) and
 * Cloud Logging-friendly structured JSON ([LogFormat.JSON]) without requiring Janino runtime
 * conditional evaluation in `logback.xml`.
 */
class LogFormatEncoder : EncoderBase<ILoggingEvent>() {
    var format: String? = null

    private lateinit var delegate: Encoder<ILoggingEvent>

    val activeFormat: LogFormat
        get() = resolveFormat(explicitFormat = format)

    override fun start() {
        val selectedFormat = resolveFormat(explicitFormat = format)
        delegate =
            when (selectedFormat) {
                LogFormat.JSON -> createJsonEncoder()
                LogFormat.PRETTY -> createPrettyEncoder()
            }
        delegate.context = context
        delegate.start()
        super.start()
    }

    override fun stop() {
        if (::delegate.isInitialized) {
            delegate.stop()
        }
        super.stop()
    }

    override fun headerBytes(): ByteArray? = delegate.headerBytes()

    override fun encode(event: ILoggingEvent): ByteArray = delegate.encode(event)

    override fun footerBytes(): ByteArray? = delegate.footerBytes()

    private fun createPrettyEncoder(): PatternLayoutEncoder =
        PatternLayoutEncoder().apply {
            pattern = PRETTY_PATTERN
        }

    private fun createJsonEncoder(): LoggingEventCompositeJsonEncoder {
        val providers =
            LoggingEventJsonProviders().apply {
                addProvider(
                    LoggingEventFormattedTimestampJsonProvider().apply {
                        fieldName = "timestamp"
                    },
                )
                addProvider(
                    LogLevelJsonProvider().apply {
                        fieldName = "severity"
                    },
                )
                addProvider(
                    MessageJsonProvider().apply {
                        fieldName = "message"
                    },
                )
                addProvider(
                    LoggerNameJsonProvider().apply {
                        fieldName = "logger"
                    },
                )
                addProvider(
                    MdcJsonProvider().apply {
                        addIncludeMdcKeyName(CorrelationId.MDC_KEY)
                    },
                )
                addProvider(AllowlistedArgumentsJsonProvider(MetricFields.ALLOWLISTED_KEYS))
                addProvider(
                    StackTraceJsonProvider().apply {
                        fieldName = "stack_trace"
                    },
                )
            }
        return LoggingEventCompositeJsonEncoder().apply {
            this.providers = providers
        }
    }

    companion object {
        const val SYSTEM_PROPERTY_LOG_FORMAT = "tempo.log.format"
        private const val PRETTY_PATTERN =
            "%d{ISO8601} %-5level [%thread] [%X{${CorrelationId.MDC_KEY}:-none}] %logger{36} - %msg%n"

        internal fun resolveFormat(
            explicitFormat: String? = null,
            systemProperty: String? = System.getProperty(SYSTEM_PROPERTY_LOG_FORMAT),
            env: Map<String, String> = System.getenv(),
        ): LogFormat {
            val candidate =
                explicitFormat?.takeIf { it.isNotBlank() }
                    ?: systemProperty?.takeIf { it.isNotBlank() }
                    ?: env[AppConfig.ENV_LOG_FORMAT]?.takeIf { it.isNotBlank() }
            val parsedCandidate = candidate?.let(LogFormat::parse)
            if (parsedCandidate != null) {
                return parsedCandidate
            }
            val parsedEnv = env[AppConfig.ENV_TEMPO_ENV]?.let(AppEnvironment::parse) ?: AppEnvironment.PRODUCTION
            return if (parsedEnv.isLocal) LogFormat.PRETTY else LogFormat.JSON
        }
    }
}

private class AllowlistedArgumentsJsonProvider(
    private val allowedFieldNames: Set<String>,
) : AbstractJsonProvider<ILoggingEvent>() {
    override fun writeTo(
        generator: JsonGenerator,
        event: ILoggingEvent,
    ) {
        val args = event.argumentArray ?: return
        for (arg in args) {
            if (arg is SingleFieldAppendingMarker && arg.fieldName in allowedFieldNames) {
                arg.writeTo(generator)
            }
        }
    }
}
