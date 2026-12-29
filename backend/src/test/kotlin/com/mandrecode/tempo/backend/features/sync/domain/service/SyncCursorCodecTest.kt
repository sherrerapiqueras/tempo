package com.mandrecode.tempo.backend.features.sync.domain.service

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.core.config.SecretValue
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCursorPayload
import org.junit.jupiter.api.Test
import java.util.Base64
import java.util.UUID

class SyncCursorCodecTest {
    private val codec = SyncCursorCodec(SecretValue("0123456789abcdef0123456789abcdef"))
    private val otherCodec = SyncCursorCodec(SecretValue("fedcba9876543210fedcba9876543210"))

    @Test
    fun `idle cursor round-trips cleanly within OpenAPI length bound`() {
        val payload =
            SyncCursorPayload(
                baseTxid = "1842",
                baseSeq = Long.MAX_VALUE,
                issuedAtMs = 1_784_628_280_000L,
            )

        val encoded = codec.encode(payload)
        assertThat(encoded.length).isAtMost(SyncConstants.MAX_CURSOR_LENGTH)
        assertThat(codec.decode(encoded)).isEqualTo(payload)
    }

    @Test
    fun `paging cursor round-trips cleanly within OpenAPI length bound`() {
        val payload =
            SyncCursorPayload(
                baseTxid = "100",
                baseSeq = 42L,
                ceilingTxid = "250",
                pageTxid = "175",
                pageSeq = 99L,
                pageEntityOrder = 3,
                pageUid = UUID.randomUUID().toString(),
                fullResync = true,
                issuedAtMs = 1_784_628_280_000L,
            )

        val encoded = codec.encode(payload)
        assertThat(encoded.length).isAtMost(SyncConstants.MAX_CURSOR_LENGTH)
        assertThat(codec.decode(encoded)).isEqualTo(payload)
    }

    @Test
    fun `tampered payload, wrong signature, and malformed cursors return null`() {
        val encoded =
            codec.encode(
                SyncCursorPayload(
                    baseTxid = "10",
                    baseSeq = 5L,
                    issuedAtMs = 1_784_628_280_000L,
                ),
            )

        assertThat(otherCodec.decode(encoded)).isNull()
        assertThat(codec.decode("")).isNull()
        assertThat(codec.decode("not-a-cursor")).isNull()
        assertThat(codec.decode("a.b.c")).isNull()
        assertThat(codec.decode("a".repeat(SyncConstants.MAX_CURSOR_LENGTH + 1))).isNull()

        val parts = encoded.split(".")
        val tamperedJson =
            String(Base64.getUrlDecoder().decode(parts[0]), Charsets.UTF_8)
                .replace("\"10\"", "\"999\"")
        val tamperedPayload =
            Base64.getUrlEncoder().withoutPadding().encodeToString(tamperedJson.toByteArray(Charsets.UTF_8))
        assertThat(codec.decode("$tamperedPayload.${parts[1]}")).isNull()
    }

    @Test
    fun `structurally invalid signed payloads are rejected`() {
        val partialPaging =
            codec.encode(
                SyncCursorPayload(
                    baseTxid = "10",
                    baseSeq = 1L,
                    pageTxid = "10",
                    issuedAtMs = 1_000L,
                ),
            )
        assertThat(codec.decode(partialPaging)).isNull()

        val badVersion =
            codec.encode(
                SyncCursorPayload(
                    version = 2,
                    baseTxid = "10",
                    baseSeq = 1L,
                    issuedAtMs = 1_000L,
                ),
            )
        assertThat(codec.decode(badVersion)).isNull()

        val negativeSeq =
            codec.encode(
                SyncCursorPayload(
                    baseTxid = "10",
                    baseSeq = -1L,
                    issuedAtMs = 1_000L,
                ),
            )
        assertThat(codec.decode(negativeSeq)).isNull()

        val nonNumericTxid =
            codec.encode(
                SyncCursorPayload(
                    baseTxid = "abc",
                    baseSeq = 1L,
                    issuedAtMs = 1_000L,
                ),
            )
        assertThat(codec.decode(nonNumericTxid)).isNull()
    }

    @Test
    fun `inconsistent idle and paging cursor combinations are rejected`() {
        val idleWithFullResync =
            codec.encode(
                SyncCursorPayload(
                    baseTxid = "0",
                    baseSeq = 0L,
                    fullResync = true,
                    issuedAtMs = 1_000L,
                ),
            )
        assertThat(codec.decode(idleWithFullResync)).isNull()

        val ceilingWithoutPaging =
            codec.encode(
                SyncCursorPayload(
                    baseTxid = "10",
                    baseSeq = 1L,
                    ceilingTxid = "20",
                    issuedAtMs = 1_000L,
                ),
            )
        assertThat(codec.decode(ceilingWithoutPaging)).isNull()

        val nonCanonicalPageUid =
            codec.encode(
                SyncCursorPayload(
                    baseTxid = "10",
                    baseSeq = 1L,
                    ceilingTxid = "20",
                    pageTxid = "15",
                    pageSeq = 2L,
                    pageEntityOrder = 3,
                    pageUid = "1-2-3-4-5",
                    issuedAtMs = 1_000L,
                ),
            )
        assertThat(codec.decode(nonCanonicalPageUid)).isNull()
    }
}
