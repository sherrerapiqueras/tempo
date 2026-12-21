package com.mandrecode.tempo.backend.core.db

import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.datetime.timestampWithTimeZone
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.time.Instant

/**
 * Maps a PostgreSQL `TIMESTAMPTZ` column directly to Kotlin's [Instant] at the JDBC boundary so
 * feature tables and domain models never import `java.time`.
 */
fun Table.timestamptz(name: String): Column<Instant> =
    timestampWithTimeZone(name).transform(
        wrap = { offsetDateTime -> offsetDateTime.toKotlinInstant() },
        unwrap = { instant -> instant.toUtcOffsetDateTime() },
    )

internal fun OffsetDateTime.toKotlinInstant(): Instant =
    Instant.fromEpochSeconds(
        epochSeconds = toEpochSecond(),
        nanosecondAdjustment = nano,
    )

internal fun Instant.toUtcOffsetDateTime(): OffsetDateTime =
    OffsetDateTime.ofInstant(
        java.time.Instant.ofEpochSecond(
            epochSeconds,
            nanosecondsOfSecond.toLong(),
        ),
        ZoneOffset.UTC,
    )
