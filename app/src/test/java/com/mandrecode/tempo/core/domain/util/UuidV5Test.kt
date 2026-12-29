package com.mandrecode.tempo.core.domain.util

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UuidV5Test {
    @Test
    fun givenRfc9562DnsTestVector_whenGenerateCalled_thenMatchesExpectedUuidV5() {
        val dnsNamespace = "6ba7b810-9dad-11d1-80b4-00c04fd430c8"

        val actual = UuidV5.generate(dnsNamespace, "www.example.com")

        assertThat(actual).isEqualTo("2ed6657d-e927-568b-95e1-2665a8aea6a2")
    }

    @Test
    fun givenSameNamespaceAndName_whenGenerateCalledTwice_thenReturnsIdenticalLowercaseUuid() {
        val ns = "7c8e5c4a-9b2f-4e1d-8a3c-6f5d4b2a1e90"

        val first = UuidV5.generate(ns, "source:next:0")
        val second = UuidV5.generate(ns, "source:next:0")

        assertThat(first).isEqualTo(second)
        assertThat(first).isEqualTo(first.lowercase())
        assertThat(first[14]).isEqualTo('5')
        assertThat(first[19]).isIn(listOf('8', '9', 'a', 'b'))
    }
}
