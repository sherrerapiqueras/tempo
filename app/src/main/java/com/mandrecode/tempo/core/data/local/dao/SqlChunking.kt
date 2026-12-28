package com.mandrecode.tempo.core.data.local.dao

/**
 * SQLite on API 24–29 (< 3.32.0) caps bound parameters at 999 (`SQLITE_MAX_VARIABLE_NUMBER`).
 * Keep headroom below that ceiling when issuing `WHERE id IN (:ids)` queries.
 */
internal const val SQLITE_IN_CHUNK_SIZE = 900

internal inline fun <T, R> List<T>.chunkedFlatMap(
    chunkSize: Int = SQLITE_IN_CHUNK_SIZE,
    block: (List<T>) -> List<R>,
): List<R> =
    when {
        isEmpty() -> emptyList()
        size <= chunkSize -> block(this)
        else -> chunked(chunkSize).flatMap(block)
    }
