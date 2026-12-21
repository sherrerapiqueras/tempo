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
        assertThat(DatabaseEnvironment.parse(null).isDevelopment).isFalse()
    }

    @Test
    fun `parse handles development, staging, and production case-insensitively`() {
        assertThat(DatabaseEnvironment.parse("development")).isEqualTo(DatabaseEnvironment.DEVELOPMENT)
        assertThat(DatabaseEnvironment.parse("  DEVELOPMENT ")).isEqualTo(DatabaseEnvironment.DEVELOPMENT)
        assertThat(DatabaseEnvironment.parse("development").isDevelopment).isTrue()

        assertThat(DatabaseEnvironment.parse("staging")).isEqualTo(DatabaseEnvironment.STAGING)
        assertThat(DatabaseEnvironment.parse("STAGING").isDevelopment).isFalse()

        assertThat(DatabaseEnvironment.parse("production")).isEqualTo(DatabaseEnvironment.PRODUCTION)
        assertThat(DatabaseEnvironment.parse("Production").isDevelopment).isFalse()
    }

    @Test
    fun `parse rejects unknown TEMPO_ENV values`() {
        assertThrows<IllegalArgumentException> { DatabaseEnvironment.parse("dev") }
        assertThrows<IllegalArgumentException> { DatabaseEnvironment.parse("qa") }
        assertThrows<IllegalArgumentException> { DatabaseEnvironment.parse("local") }
    }
}
