package com.mandrecode.tempo.backend.core.db

import com.google.common.truth.Truth.assertThat
import org.jetbrains.exposed.v1.core.Table
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.time.Instant

class ExposedColumnTypesTest {
    private object TestTimestampsTable : Table("test_timestamps") {
        val recordedAt = timestamptz("recorded_at")
    }

    @Test
    fun `Instant and UTC OffsetDateTime round-trip losslessly`() {
        val instant = Instant.parse("2026-06-15T14:30:45.123456Z")

        val offsetDateTime = instant.toUtcOffsetDateTime()
        assertThat(offsetDateTime.offset).isEqualTo(ZoneOffset.UTC)
        assertThat(offsetDateTime.toKotlinInstant()).isEqualTo(instant)
        assertThat(TestTimestampsTable.recordedAt.columnType.valueFromDB(offsetDateTime)).isEqualTo(instant)
    }

    @Test
    fun `timestamptz normalizes non-UTC OffsetDateTime to exact UTC Instant`() {
        val madridSummerTime = OffsetDateTime.of(2026, 6, 15, 16, 30, 45, 123_456_000, ZoneOffset.ofHours(2))
        val expected = Instant.parse("2026-06-15T14:30:45.123456Z")

        assertThat(madridSummerTime.toKotlinInstant()).isEqualTo(expected)
        assertThat(TestTimestampsTable.recordedAt.columnType.valueFromDB(madridSummerTime)).isEqualTo(expected)
    }
}
