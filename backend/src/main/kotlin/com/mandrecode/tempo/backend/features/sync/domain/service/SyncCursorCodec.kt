package com.mandrecode.tempo.backend.features.sync.domain.service

import com.mandrecode.tempo.backend.core.config.SecretValue
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCursorPayload
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Encodes and verifies opaque HMAC-SHA256-signed base64url sync cursors.
 *
 * Derives its signing key from `AUTH_TOKEN_PEPPER` using domain separation so no additional
 * runtime secret is required and tampered cursors are rejected uniformly with `400`.
 */
class SyncCursorCodec(
    pepper: SecretValue,
) {
    private val signingKey: SecretKeySpec = deriveCursorSigningKey(pepper)

    fun encode(payload: SyncCursorPayload): String {
        val jsonBytes =
            CURSOR_JSON
                .encodeToString(SyncCursorPayload.serializer(), payload)
                .toByteArray(Charsets.UTF_8)
        val encodedPayload = BASE64_ENCODER.encodeToString(jsonBytes)
        val encodedSig = BASE64_ENCODER.encodeToString(computeHmac(jsonBytes))
        val token = "$encodedPayload.$encodedSig"
        require(token.length <= SyncConstants.MAX_CURSOR_LENGTH) {
            "Encoded sync cursor exceeds ${SyncConstants.MAX_CURSOR_LENGTH} characters"
        }
        return token
    }

    fun decode(rawCursor: String): SyncCursorPayload? =
        splitSignedCursor(rawCursor)?.let { (encodedPayload, encodedSig) ->
            val payloadBytes = decodeBase64UrlOrNull(encodedPayload)
            val presentedSig = decodeBase64UrlOrNull(encodedSig)
            val validSignature =
                payloadBytes != null &&
                    presentedSig != null &&
                    MessageDigest.isEqual(presentedSig, computeHmac(payloadBytes))
            if (validSignature) parseAndValidatePayload(checkNotNull(payloadBytes)) else null
        }

    private fun splitSignedCursor(rawCursor: String): Pair<String, String>? {
        val validLength = rawCursor.isNotBlank() && rawCursor.length <= SyncConstants.MAX_CURSOR_LENGTH
        val dotIndex = if (validLength) rawCursor.indexOf('.') else -1
        val singleDot =
            dotIndex > 0 &&
                dotIndex < rawCursor.lastIndex &&
                rawCursor.indexOf('.', dotIndex + 1) < 0
        return if (singleDot) {
            rawCursor.substring(0, dotIndex) to rawCursor.substring(dotIndex + 1)
        } else {
            null
        }
    }

    private fun parseAndValidatePayload(payloadBytes: ByteArray): SyncCursorPayload? =
        try {
            CURSOR_JSON
                .decodeFromString(SyncCursorPayload.serializer(), payloadBytes.decodeToString())
                .takeIf(::isPayloadStructurallyValid)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun isPayloadStructurallyValid(payload: SyncCursorPayload): Boolean {
        val validHeader =
            payload.version == SyncConstants.CURSOR_VERSION &&
                isUnsignedLongDecimal(payload.baseTxid) &&
                payload.baseSeq >= 0L &&
                payload.issuedAtMs >= 0L
        val pagingFields =
            listOf(payload.pageTxid, payload.pageSeq, payload.pageEntityOrder, payload.pageUid)
        val isIdle =
            payload.ceilingTxid == null &&
                pagingFields.all { it == null } &&
                !payload.fullResync
        val isPaging =
            payload.ceilingTxid != null &&
                isUnsignedLongDecimal(payload.ceilingTxid) &&
                pagingFields.all { it != null } &&
                isUnsignedLongDecimal(checkNotNull(payload.pageTxid)) &&
                checkNotNull(payload.pageSeq) >= 0L &&
                checkNotNull(payload.pageEntityOrder) in MIN_ENTITY_ORDER..MAX_ENTITY_ORDER &&
                parseSyncUuid(checkNotNull(payload.pageUid)) != null
        return validHeader && (isIdle || isPaging)
    }

    private fun computeHmac(data: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_SHA256)
        mac.init(signingKey)
        return mac.doFinal(data)
    }

    companion object {
        private const val HMAC_SHA256 = "HmacSHA256"
        private const val DOMAIN_LABEL = "tempo-sync-cursor-v1"
        private const val MIN_ENTITY_ORDER = 1
        private const val MAX_ENTITY_ORDER = 5
        private val BASE64_ENCODER: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
        private val BASE64_DECODER: Base64.Decoder = Base64.getUrlDecoder()
        private val CURSOR_JSON =
            Json {
                ignoreUnknownKeys = false
                explicitNulls = false
                encodeDefaults = true
            }

        private fun deriveCursorSigningKey(pepper: SecretValue): SecretKeySpec {
            val mac = Mac.getInstance(HMAC_SHA256)
            mac.init(SecretKeySpec(pepper.value.toByteArray(Charsets.UTF_8), HMAC_SHA256))
            val derived = mac.doFinal(DOMAIN_LABEL.toByteArray(Charsets.UTF_8))
            return SecretKeySpec(derived, HMAC_SHA256)
        }

        private fun decodeBase64UrlOrNull(encoded: String): ByteArray? =
            try {
                BASE64_DECODER.decode(encoded)
            } catch (_: IllegalArgumentException) {
                null
            }

        internal fun isUnsignedLongDecimal(raw: String): Boolean =
            raw.isNotEmpty() && raw.all { it in '0'..'9' } && raw.toULongOrNull() != null
    }
}
