package com.mandrecode.tempo.backend.features.sharing.domain.service

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.core.config.SecretValue
import com.mandrecode.tempo.backend.features.sharing.domain.model.CategoryInvite
import com.mandrecode.tempo.backend.features.sharing.domain.model.CreatedCategoryInvite
import com.mandrecode.tempo.backend.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryInviteCreatedResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryInviteDto
import com.mandrecode.tempo.backend.features.sharing.dto.InviteTokenRequestDto
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID
import kotlin.time.Instant

class InviteTokenCodecTest {
    private val pepper = SecretValue("test-token-pepper-with-more-than-thirty-two-bytes-abcd")
    private val otherPepper = SecretValue("other-token-pepper-with-more-than-thirty-two-bytes-xyz")
    private val codec = InviteTokenCodec(pepper)

    @Test
    fun `rejects pepper shorter than 32 bytes`() {
        assertThrows<IllegalArgumentException> {
            InviteTokenCodec(SecretValue("too-short"))
        }
    }

    @Test
    fun `generateToken emits unique 43-char unpadded base64url strings`() {
        val first = codec.generateToken()
        val second = codec.generateToken()

        assertThat(first).hasLength(43)
        assertThat(second).hasLength(43)
        assertThat(first).isNotEqualTo(second)
        assertThat(codec.isValidTokenSyntax(first)).isTrue()
        assertThat(first).doesNotContain("=")
        assertThat(first).doesNotContain("+")
        assertThat(first).doesNotContain("/")
    }

    @Test
    fun `hashToken is deterministic 64-char lowercase hex and pepper-sensitive`() {
        val token = codec.generateToken()
        val hash1 = codec.hashToken(token)
        val hash2 = codec.hashToken(token)
        val otherHash = InviteTokenCodec(otherPepper).hashToken(token)

        assertThat(hash1).hasLength(64)
        assertThat(hash1).matches("^[0-9a-f]{64}$")
        assertThat(hash1).isEqualTo(hash2)
        assertThat(hash1).isNotEqualTo(otherHash)
        assertThat(hash1).doesNotContain(token)
    }

    @Test
    fun `isValidTokenSyntax validates length and base64url alphabet`() {
        assertThat(codec.isValidTokenSyntax("a".repeat(22))).isTrue()
        assertThat(codec.isValidTokenSyntax("A_b-9".repeat(20))).isTrue()
        assertThat(codec.isValidTokenSyntax("a".repeat(21))).isFalse()
        assertThat(codec.isValidTokenSyntax("a".repeat(129))).isFalse()
        assertThat(codec.isValidTokenSyntax("invalid+token/with=padding123456")).isFalse()
        assertThat(codec.isValidTokenSyntax("has space in token 123456789")).isFalse()
    }

    @Test
    fun `buildInviteUrl places token exclusively in URL fragment`() {
        val token = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-abcde"
        val url = codec.buildInviteUrl("https://tempo.mandrecode.com///", token)

        assertThat(url).isEqualTo("https://tempo.mandrecode.com/invite#$token")
        assertThat(url).doesNotContain("?")
    }

    @Test
    fun `token-bearing models and DTOs redact token and inviteUrl in toString`() {
        val rawToken = "secret-raw-token-value-1234567890abcdefghijk"
        val inviteUrl = "https://tempo.mandrecode.com/invite#$rawToken"
        val created =
            CreatedCategoryInvite(
                invite =
                    CategoryInvite(
                        inviteId = UUID.randomUUID(),
                        categoryUid = UUID.randomUUID(),
                        role = ShareableRole.EDITOR,
                        createdAt = Instant.parse("2026-07-21T10:00:00Z"),
                        expiresAt = Instant.parse("2026-07-28T10:00:00Z"),
                        maxUses = 1,
                        useCount = 0,
                    ),
                token = rawToken,
                inviteUrl = inviteUrl,
            )
        assertThat(created.toString()).doesNotContain(rawToken)
        assertThat(created.toString()).contains(SecretValue.REDACTED)

        val requestDto = InviteTokenRequestDto(rawToken)
        assertThat(requestDto.toString()).doesNotContain(rawToken)
        assertThat(requestDto.toString()).contains(SecretValue.REDACTED)

        val responseDto =
            CategoryInviteCreatedResponseDto(
                invite =
                    CategoryInviteDto(
                        inviteId = UUID.randomUUID().toString(),
                        categoryUid = UUID.randomUUID().toString(),
                        role = ShareableRole.EDITOR,
                        createdAt = "2026-07-21T10:00:00Z",
                        expiresAt = "2026-07-28T10:00:00Z",
                        maxUses = 1,
                        useCount = 0,
                    ),
                token = rawToken,
                inviteUrl = inviteUrl,
            )
        assertThat(responseDto.toString()).doesNotContain(rawToken)
        assertThat(responseDto.toString()).contains(SecretValue.REDACTED)
    }
}
