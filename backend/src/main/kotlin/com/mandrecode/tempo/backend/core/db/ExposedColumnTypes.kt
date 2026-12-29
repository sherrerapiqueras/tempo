package com.mandrecode.tempo.backend.core.db

import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.ColumnType
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.datetime.timestampWithTimeZone
import org.postgresql.util.PGobject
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

/**
 * Maps a PostgreSQL 64-bit `xid8` transaction-ID column to its canonical unsigned decimal string
 * representation via [PGobject], preserving full 64-bit precision and PgBouncer compatibility.
 */
fun Table.xid8(name: String): Column<String> = registerColumn(name, Xid8ColumnType())

/**
 * Maps a PostgreSQL `JSONB` column to its raw JSON string via [PGobject], avoiding implicit text
 * binding errors and keeping serialization strictly controlled at repository boundaries.
 */
fun Table.jsonbText(name: String): Column<String> = registerColumn(name, JsonbTextColumnType())

private class Xid8ColumnType : ColumnType<String>() {
    override fun sqlType(): String = "XID8"

    override fun valueFromDB(value: Any): String =
        when (value) {
            is PGobject -> value.value.orEmpty()
            else -> value.toString()
        }

    override fun notNullValueToDB(value: String): Any =
        PGobject().apply {
            type = "xid8"
            this.value = value
        }
}

private class JsonbTextColumnType : ColumnType<String>() {
    override fun sqlType(): String = "JSONB"

    override fun valueFromDB(value: Any): String =
        when (value) {
            is PGobject -> value.value.orEmpty()
            else -> value.toString()
        }

    override fun notNullValueToDB(value: String): Any =
        PGobject().apply {
            type = "jsonb"
            this.value = value
        }
}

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
