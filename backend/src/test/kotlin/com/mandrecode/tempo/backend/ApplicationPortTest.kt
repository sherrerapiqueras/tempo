package com.mandrecode.tempo.backend

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ApplicationPortTest {
    @Test
    fun `resolvePort returns default 8080 when env var is null or blank`() {
        assertThat(resolvePort(null)).isEqualTo(8080)
        assertThat(resolvePort("")).isEqualTo(8080)
        assertThat(resolvePort("   ")).isEqualTo(8080)
    }

    @Test
    fun `resolvePort parses valid trimmed port values`() {
        assertThat(resolvePort("1")).isEqualTo(1)
        assertThat(resolvePort(" 9090 ")).isEqualTo(9090)
        assertThat(resolvePort("65535")).isEqualTo(65535)
    }

    @Test
    fun `resolvePort throws IllegalArgumentException on non-numeric or out-of-range port values`() {
        assertThrows<IllegalArgumentException> { resolvePort("abc") }
        assertThrows<IllegalArgumentException> { resolvePort("0") }
        assertThrows<IllegalArgumentException> { resolvePort("-1") }
        assertThrows<IllegalArgumentException> { resolvePort("65536") }
    }
}
