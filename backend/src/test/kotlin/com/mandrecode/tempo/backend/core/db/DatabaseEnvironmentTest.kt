package com.mandrecode.tempo.backend.core.db

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class DatabaseEnvironmentTest {
    @Test
    fun `parse defaults to PRODUCTION when null or blank`() {
        assertThat(DatabaseEnvironment.parse(null)).isEqualTo(DatabaseEnvironment.PRODUCTION)
        assertThat(DatabaseEnvironment.parse("")).isEqualTo(DatabaseEnvironment.PRODUCTION)
        assertThat(DatabaseEnvironment.parse("   ")).isEqualTo(DatabaseEnvironment.PRODUCTION)
        assertThat(DatabaseEnvironment.parse(null).isLocal).isFalse()
    }

    @Test
    fun `parse handles local, testing, and production case-insensitively`() {
        assertThat(DatabaseEnvironment.parse("local")).isEqualTo(DatabaseEnvironment.LOCAL)
        assertThat(DatabaseEnvironment.parse("  LOCAL ")).isEqualTo(DatabaseEnvironment.LOCAL)
        assertThat(DatabaseEnvironment.parse("local").isLocal).isTrue()

        assertThat(DatabaseEnvironment.parse("testing")).isEqualTo(DatabaseEnvironment.TESTING)
        assertThat(DatabaseEnvironment.parse("TESTING").isLocal).isFalse()

        assertThat(DatabaseEnvironment.parse("production")).isEqualTo(DatabaseEnvironment.PRODUCTION)
        assertThat(DatabaseEnvironment.parse("Production").isLocal).isFalse()
    }

    @Test
    fun `parse rejects unknown TEMPO_ENV values`() {
        assertThrows<IllegalArgumentException> { DatabaseEnvironment.parse("dev") }
        assertThrows<IllegalArgumentException> { DatabaseEnvironment.parse("development") }
        assertThrows<IllegalArgumentException> { DatabaseEnvironment.parse("staging") }
        assertThrows<IllegalArgumentException> { DatabaseEnvironment.parse("qa") }
    }
}
