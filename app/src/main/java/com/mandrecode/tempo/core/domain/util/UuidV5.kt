package com.mandrecode.tempo.core.domain.util

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

/**
 * Pure-Kotlin RFC 9562 (formerly RFC 4122) UUIDv5 (SHA-1 name-based) generator.
 *
 * Output is always lowercase canonical form (`xxxxxxxx-xxxx-5xxx-yxxx-xxxxxxxxxxxx`).
 */
object UuidV5 {
    private const val NAMESPACE_BYTES = 16
    private const val VERSION_BYTE_INDEX = 6
    private const val VARIANT_BYTE_INDEX = 8
    private const val VERSION_MASK = 0x0F
    private const val VERSION_5_BITS = 0x50
    private const val VARIANT_MASK = 0x3F
    private const val VARIANT_RFC9562_BITS = 0x80

    fun generate(
        namespaceUuid: String,
        name: String,
    ): String {
        val namespace = UUID.fromString(namespaceUuid)
        val digest = MessageDigest.getInstance("SHA-1")
        val namespaceBytes =
            ByteBuffer
                .allocate(NAMESPACE_BYTES)
                .putLong(namespace.mostSignificantBits)
                .putLong(namespace.leastSignificantBits)
                .array()
        digest.update(namespaceBytes)
        digest.update(name.toByteArray(Charsets.UTF_8))
        val hash = digest.digest()

        hash[VERSION_BYTE_INDEX] = ((hash[VERSION_BYTE_INDEX].toInt() and VERSION_MASK) or VERSION_5_BITS).toByte()
        hash[VARIANT_BYTE_INDEX] =
            ((hash[VARIANT_BYTE_INDEX].toInt() and VARIANT_MASK) or VARIANT_RFC9562_BITS).toByte()

        val resultBuffer = ByteBuffer.wrap(hash, 0, NAMESPACE_BYTES)
        val msb = resultBuffer.long
        val lsb = resultBuffer.long
        return UUID(msb, lsb).toString()
    }
}
