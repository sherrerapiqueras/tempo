package com.mandrecode.tempo.core.domain.util

private const val ZERO = '0'
private const val LAST_DIGIT = 'z'
private const val SMALLEST_INTEGER = "A00000000000000000000000000"
private val VALID_REGEX = Regex("^[!-~]+$")

/**
 * Pure-Kotlin lexicographical fractional indexing over base-62 ASCII digits (`0-9A-Za-z`).
 *
 * Implements the variable-length integer-prefix scheme (Greenspan / Rocicorp) so:
 * - prepending, appending, and inserting between arbitrary keys only mutates the moved record,
 * - every generated key matches the OpenAPI `rank` pattern `^[!-~]+$`, and
 * - plain ASCII byte-order comparisons (`<`, SQLite `BINARY` `ORDER BY rank ASC`) agree globally.
 */
object FractionalRank {
    const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    const val FIRST_KEY = "a0"
    const val MAX_RANK_LENGTH = 64
    const val MAX_CONTRACT_LENGTH = 128

    /** Returns `true` when [rank] is a canonical base-62 order key within the OpenAPI length limit. */
    fun isValid(rank: String): Boolean =
        rank.length in 1..MAX_CONTRACT_LENGTH &&
            VALID_REGEX.matches(rank) &&
            runCatching { validateOrderKey(rank) }.isSuccess

    /** Returns a key strictly greater than [prev]. */
    fun after(prev: String?): String = between(prev, null)

    /** Returns a key strictly less than [next]. */
    fun before(next: String?): String = between(null, next)

    /**
     * Generates a single key strictly between [prev] and [next].
     *
     * Passing `null` for either bound leaves that side open.
     *
     * @throws IllegalArgumentException if both bounds are non-null and `prev >= next`, or if a
     *   bound cannot be parsed as a valid fractional key.
     */
    @Suppress("CyclomaticComplexMethod", "ReturnCount")
    fun between(
        prev: String?,
        next: String?,
    ): String {
        if (prev != null) validateOrderKey(prev)
        if (next != null) validateOrderKey(next)
        require(prev == null || next == null || prev < next) {
            "prev must be strictly less than next (prev=$prev, next=$next)"
        }

        if (prev == null && next == null) return FIRST_KEY

        if (prev == null) {
            val b = requireNotNull(next)
            val ib = getIntegerPart(b)
            val fb = b.substring(ib.length)
            if (ib == SMALLEST_INTEGER) {
                return ib + midpoint("", fb)
            }
            if (ib < b) return ib
            val res = decrementInteger(ib)
            requireNotNull(res) { "Cannot generate a key smaller than $SMALLEST_INTEGER" }
            return res
        }

        if (next == null) {
            val ia = getIntegerPart(prev)
            val fa = prev.substring(ia.length)
            val i = incrementInteger(ia)
            return i ?: (ia + midpoint(fa, null))
        }

        val ia = getIntegerPart(prev)
        val fa = prev.substring(ia.length)
        val ib = getIntegerPart(next)
        val fb = next.substring(ib.length)
        if (ia == ib) {
            return ia + midpoint(fa, fb)
        }
        val i = incrementInteger(ia)
        requireNotNull(i) { "Cannot increment integer part $ia" }
        return if (i < next) i else ia + midpoint(fa, null)
    }

    /**
     * Generates [count] strictly increasing keys between optional [start] and [end].
     *
     * Unbounded calls increment sequentially (`a0`, `a1`, ...). Bounded calls use balanced binary
     * subdivision so generated keys stay short (`O(log count)`).
     */
    fun generateNKeys(
        count: Int,
        start: String? = null,
        end: String? = null,
    ): List<String> {
        require(count >= 0) { "count must be non-negative (was $count)" }
        return when {
            count == 0 -> emptyList()
            count == 1 -> listOf(between(start, end))
            end == null -> generateAfterKeys(count, start)
            start == null -> generateBeforeKeys(count, end)
            else -> generateBoundedKeys(count, start, end)
        }
    }

    /**
     * Computes a midpoint key for reordering a sibling between [prev] and [next].
     *
     * Returns `null` if a collision (`prev >= next`) or the [MAX_RANK_LENGTH] guard requires
     * rebalancing the sibling list instead.
     */
    fun tryBetweenOrNull(
        prev: String?,
        next: String?,
    ): String? {
        val invalid = prev != null && next != null && prev >= next
        return if (invalid) {
            null
        } else {
            runCatching { between(prev, next) }.getOrNull()?.takeIf {
                it.length <= MAX_RANK_LENGTH &&
                    (prev == null || prev < it) &&
                    (next == null || it < next)
            }
        }
    }

    /**
     * Rebalances [count] items inside the bounds of [existingRanks] so bloated (>64-char) or
     * colliding keys are shortened without spilling past neighboring slices.
     */
    fun rebalanceSlice(
        existingRanks: List<String>,
        count: Int,
    ): List<String> {
        require(count >= 0) { "count must be non-negative (was $count)" }
        return when (count) {
            0 -> {
                emptyList()
            }

            1 -> {
                val kept = existingRanks.firstOrNull()?.takeIf { isValid(it) && it.length <= MAX_RANK_LENGTH }
                listOf(kept ?: FIRST_KEY)
            }

            else -> {
                computeBoundedSlice(existingRanks, count)
            }
        }
    }
}

private fun computeBoundedSlice(
    existingRanks: List<String>,
    count: Int,
): List<String> {
    val valid =
        existingRanks
            .filter { FractionalRank.isValid(it) && it.length <= FractionalRank.MAX_RANK_LENGTH }
            .sorted()
    val minRank = valid.firstOrNull()
    val maxRank = valid.lastOrNull()
    val bounded =
        when {
            minRank == null || maxRank == null -> {
                null
            }

            minRank < maxRank -> {
                listOf(minRank) + FractionalRank.generateNKeys(count - 2, start = minRank, end = maxRank) + maxRank
            }

            else -> {
                runCatching { FractionalRank.after(minRank) }.getOrNull()?.let { upper ->
                    listOf(minRank) + FractionalRank.generateNKeys(count - 1, start = minRank, end = upper)
                }
            }
        }
    return bounded?.takeIf { keys -> keys.all { it.length <= FractionalRank.MAX_RANK_LENGTH } }
        ?: FractionalRank.generateNKeys(count)
}

private fun generateAfterKeys(
    count: Int,
    start: String?,
): List<String> {
    var current = FractionalRank.between(start, null)
    return buildList(count) {
        add(current)
        repeat(count - 1) {
            current = FractionalRank.between(current, null)
            add(current)
        }
    }
}

private fun generateBeforeKeys(
    count: Int,
    end: String,
): List<String> {
    var current = FractionalRank.between(null, end)
    val reversed =
        buildList(count) {
            add(current)
            repeat(count - 1) {
                current = FractionalRank.between(null, current)
                add(current)
            }
        }
    return reversed.asReversed()
}

private fun generateBoundedKeys(
    count: Int,
    start: String,
    end: String,
): List<String> {
    val midIndex = count / 2
    val midKey = FractionalRank.between(start, end)
    val left = FractionalRank.generateNKeys(midIndex, start, midKey)
    val right = FractionalRank.generateNKeys(count - midIndex - 1, midKey, end)
    return left + midKey + right
}

private fun validateOrderKey(key: String) {
    require(key.isNotEmpty()) { "Fractional rank key must not be empty" }
    require(key != SMALLEST_INTEGER) { "Fractional rank key must be greater than $SMALLEST_INTEGER" }
    val integerPart = getIntegerPart(key)
    val fractionPart = key.substring(integerPart.length)
    require(!fractionPart.endsWith(ZERO)) {
        "Fractional rank key must not have trailing zero in fraction part: $key"
    }
    require(key.all { it in FractionalRank.ALPHABET }) {
        "Fractional rank key contains characters outside base-62 alphabet: $key"
    }
}

private fun getIntegerLength(head: Char): Int =
    when (head) {
        in 'a'..'z' -> head - 'a' + 2
        in 'A'..'Z' -> 'Z' - head + 2
        else -> throw IllegalArgumentException("Invalid order key head: $head")
    }

private fun getIntegerPart(key: String): String {
    val len = getIntegerLength(key[0])
    require(len <= key.length) { "Invalid order key (truncated integer part): $key" }
    return key.substring(0, len)
}

private fun midpoint(
    a: String,
    b: String?,
): String {
    require(b == null || a < b) { "midpoint requires a < b ($a, $b)" }
    require(!a.endsWith(ZERO) && (b == null || !b.endsWith(ZERO))) {
        "midpoint inputs must not have trailing zeroes ($a, $b)"
    }
    if (b != null) {
        var n = 0
        while ((a.getOrNull(n) ?: ZERO) == b[n]) {
            n++
        }
        if (n > 0) {
            return b.substring(0, n) + midpoint(a.drop(n), b.drop(n))
        }
    }

    val digitA = if (a.isEmpty()) 0 else FractionalRank.ALPHABET.indexOf(a[0])
    val digitB = if (b == null) FractionalRank.ALPHABET.length else FractionalRank.ALPHABET.indexOf(b[0])
    return if (digitB - digitA > 1) {
        val midDigit = (digitA + digitB + 1) / 2
        FractionalRank.ALPHABET[midDigit].toString()
    } else if (b != null && b.length > 1) {
        b.substring(0, 1)
    } else {
        FractionalRank.ALPHABET[digitA] + midpoint(a.drop(1), null)
    }
}

private fun incrementInteger(x: String): String? {
    val chars = x.toCharArray()
    val head = chars[0]
    val digits = chars.copyOfRange(1, chars.size)
    var carry = true
    for (i in digits.lastIndex downTo 0) {
        if (!carry) break
        val nextIdx = FractionalRank.ALPHABET.indexOf(digits[i]) + 1
        if (nextIdx == FractionalRank.ALPHABET.length) {
            digits[i] = ZERO
        } else {
            digits[i] = FractionalRank.ALPHABET[nextIdx]
            carry = false
        }
    }
    if (!carry) return head + String(digits)
    return when (head) {
        'Z' -> {
            FractionalRank.FIRST_KEY
        }

        'z' -> {
            null
        }

        else -> {
            val newHead = head + 1
            if (newHead > 'a') {
                newHead + String(digits) + ZERO
            } else {
                newHead + String(digits.copyOfRange(0, digits.size - 1))
            }
        }
    }
}

private fun decrementInteger(x: String): String? {
    val chars = x.toCharArray()
    val head = chars[0]
    val digits = chars.copyOfRange(1, chars.size)
    var borrow = true
    for (i in digits.lastIndex downTo 0) {
        if (!borrow) break
        val prevIdx = FractionalRank.ALPHABET.indexOf(digits[i]) - 1
        if (prevIdx == -1) {
            digits[i] = LAST_DIGIT
        } else {
            digits[i] = FractionalRank.ALPHABET[prevIdx]
            borrow = false
        }
    }
    if (!borrow) return head + String(digits)
    return when (head) {
        'a' -> {
            "Z$LAST_DIGIT"
        }

        'A' -> {
            null
        }

        else -> {
            val newHead = head - 1
            if (newHead < 'Z') {
                newHead + String(digits) + LAST_DIGIT
            } else {
                newHead + String(digits.copyOfRange(0, digits.size - 1))
            }
        }
    }
}
