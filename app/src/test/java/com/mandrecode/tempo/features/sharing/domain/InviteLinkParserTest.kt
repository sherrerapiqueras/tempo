package com.mandrecode.tempo.features.sharing.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class InviteLinkParserTest {
    private val host = "tempo.mandrecode.com"
    private val validToken = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-abcde"

    @Test
    fun givenHttpsAndCustomSchemeFragmentLinks_whenParsed_thenReturnToken() {
        assertThat(InviteLinkParser.parseToken("https://$host/invite#$validToken", host))
            .isEqualTo(validToken)
        assertThat(InviteLinkParser.parseToken("https://TEMPO.MANDRECODE.COM/invite/#$validToken", host))
            .isEqualTo(validToken)
        assertThat(InviteLinkParser.parseToken("tempo://invite#$validToken", host))
            .isEqualTo(validToken)
        assertThat(InviteLinkParser.parseToken("tempo://invite/#$validToken", host))
            .isEqualTo(validToken)
    }

    @Test
    fun givenHttpInviteLink_whenParsed_thenOnlyAcceptedWhenInsecureAllowed() {
        val url = "http://localhost:8080/invite#$validToken"
        assertThat(InviteLinkParser.parseToken(url, "localhost", allowInsecureHttp = false)).isNull()
        assertThat(InviteLinkParser.parseToken(url, "localhost", allowInsecureHttp = true)).isEqualTo(validToken)
    }

    @Test
    fun givenQueryOnlyEmptyOrInvalidLinks_whenParsed_thenReturnNull() {
        assertThat(InviteLinkParser.parseToken("https://$host/invite?token=$validToken", host)).isNull()
        assertThat(InviteLinkParser.parseToken("https://$host/invite#", host)).isNull()
        assertThat(InviteLinkParser.parseToken("https://$host/invite", host)).isNull()
        assertThat(InviteLinkParser.parseToken("https://evil.example/invite#$validToken", host)).isNull()
        assertThat(InviteLinkParser.parseToken("https://evil.example@$host/invite#$validToken", host)).isNull()
        assertThat(InviteLinkParser.parseToken("https://$host/other#$validToken", host)).isNull()
        assertThat(InviteLinkParser.parseToken("tempo://invite?token=$validToken", host)).isNull()
        assertThat(InviteLinkParser.parseToken("tempo://user@invite#$validToken", host)).isNull()
        assertThat(InviteLinkParser.parseToken("tempo://other#$validToken", host)).isNull()
        assertThat(InviteLinkParser.parseToken("tempo://invite/extra#$validToken", host)).isNull()
        assertThat(InviteLinkParser.parseToken("tempo://invite?x=1#$validToken", host)).isNull()
        assertThat(InviteLinkParser.parseToken("https:///invite#$validToken", host)).isNull()
        assertThat(InviteLinkParser.parseToken("http:///invite#$validToken", host, allowInsecureHttp = true)).isNull()
        assertThat(InviteLinkParser.parseToken("https://$host/invite#$validToken", "")).isNull()
        assertThat(InviteLinkParser.parseToken("mailto:a@b.com#$validToken", host)).isNull()
        assertThat(InviteLinkParser.parseToken("https://[bad#$validToken", host)).isNull()
        assertThat(InviteLinkParser.parseToken("https://$host/invite#short", host)).isNull()
        assertThat(InviteLinkParser.parseToken("https://$host/invite#${"a".repeat(129)}", host)).isNull()
        assertThat(InviteLinkParser.parseToken("not a uri", host)).isNull()
    }
}
