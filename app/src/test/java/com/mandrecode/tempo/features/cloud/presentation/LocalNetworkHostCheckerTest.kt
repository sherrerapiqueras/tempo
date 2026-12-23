package com.mandrecode.tempo.features.cloud.presentation

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LocalNetworkHostCheckerTest {
    @Test
    fun `returns true for emulator host alias and private IPv4 ranges`() {
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://10.0.2.2:8080")).isTrue()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://10.255.255.1:8080/v1")).isTrue()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://172.16.0.1:8080")).isTrue()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://172.31.255.254:8080")).isTrue()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://192.168.1.42:8080")).isTrue()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://169.254.1.1:8080")).isTrue()
    }

    @Test
    fun `returns true for IPv6 ULA, link-local, and mDNS local hosts`() {
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://[fc00::1]:8080")).isTrue()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://[fd12:3456::1]:8080")).isTrue()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://[fe80::1%25wlan0]:8080")).isTrue()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://[febf::1]:8080")).isTrue()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://devbox.local:8080")).isTrue()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://DEVBOX.LOCAL:8080")).isTrue()
    }

    @Test
    fun `returns false for loopback, public hosts, blank, and malformed URLs`() {
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("   ")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://localhost:8080")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://127.0.0.1:8080")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://[::1]:8080")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://[2001:db8::1]:8080")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://[not-hex::1]:8080")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("https://api.tempo.example")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://.local:8080")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://172.15.0.1:8080")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://172.32.0.1:8080")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://192.169.0.1:8080")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://169.253.0.1:8080")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://8.8.8.8:8080")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://10.256.0.1:8080")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("http://10.0.1:8080")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("not a valid url")).isFalse()
        assertThat(LocalNetworkHostChecker.isLocalNetworkUrl("relative/path")).isFalse()
    }
}
