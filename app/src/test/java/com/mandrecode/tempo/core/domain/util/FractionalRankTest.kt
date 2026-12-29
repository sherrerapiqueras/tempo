package com.mandrecode.tempo.core.domain.util

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class FractionalRankTest {
    private val openApiRankPattern = Regex("^[!-~]+$")

    @Test
    fun givenNoBounds_whenBetweenCalled_thenReturnsFirstKey() {
        val rank = FractionalRank.between(null, null)

        assertThat(rank).isEqualTo(FractionalRank.FIRST_KEY)
        assertThat(FractionalRank.isValid(rank)).isTrue()
        assertThat(openApiRankPattern.matches(rank)).isTrue()
    }

    @Test
    fun givenSequentialAppends_whenGenerated_thenKeysStayStrictlyIncreasingAndValid() {
        val keys = FractionalRank.generateNKeys(500)

        assertThat(keys).hasSize(500)
        for (i in 0 until keys.lastIndex) {
            assertThat(keys[i]).isLessThan(keys[i + 1])
            assertThat(openApiRankPattern.matches(keys[i])).isTrue()
        }
        assertThat(openApiRankPattern.matches(keys.last())).isTrue()
    }

    @Test
    fun givenRepeatedPrepends_whenBeforeCalled_thenKeysStayStrictlyDecreasing() {
        var current = FractionalRank.FIRST_KEY
        repeat(100) {
            val previous = FractionalRank.before(current)
            assertThat(previous).isLessThan(current)
            assertThat(FractionalRank.isValid(previous)).isTrue()
            current = previous
        }
    }

    @Test
    fun givenTwoNeighbors_whenBetweenCalledRepeatedly_thenStaysStrictlyOrderedAndEventuallyTriggersLengthGuard() {
        val prev = "a0"
        var next = "a1"
        repeat(FractionalRank.MAX_RANK_LENGTH * 8) {
            val mid = FractionalRank.between(prev, next)
            assertThat(mid).isGreaterThan(prev)
            assertThat(mid).isLessThan(next)
            assertThat(openApiRankPattern.matches(mid)).isTrue()
            next = mid
            if (mid.length > FractionalRank.MAX_RANK_LENGTH) return@repeat
        }
        assertThat(next.length).isGreaterThan(FractionalRank.MAX_RANK_LENGTH)
        assertThat(FractionalRank.tryBetweenOrNull(prev, next)).isNull()
    }

    @Test
    fun givenBoundedRange_whenGenerateNKeysCalled_thenReturnsBalancedStrictlyOrderedKeys() {
        val keys = FractionalRank.generateNKeys(count = 20, start = "a0", end = "a1")

        assertThat(keys).hasSize(20)
        assertThat(keys.first()).isGreaterThan("a0")
        assertThat(keys.last()).isLessThan("a1")
        for (i in 0 until keys.lastIndex) {
            assertThat(keys[i]).isLessThan(keys[i + 1])
            assertThat(keys[i].length).isAtMost(FractionalRank.MAX_RANK_LENGTH)
        }
    }

    @Test
    fun givenLeftOpenBound_whenGenerateNKeysCalled_thenReturnsKeysBeforeEndInAscendingOrder() {
        val keys = FractionalRank.generateNKeys(count = 5, start = null, end = "a0")

        assertThat(keys).hasSize(5)
        assertThat(keys.last()).isLessThan("a0")
        for (i in 0 until keys.lastIndex) {
            assertThat(keys[i]).isLessThan(keys[i + 1])
        }
    }

    @Test
    fun givenEqualOrInvertedBounds_whenBetweenOrTryBetweenCalled_thenThrowsOrReturnsNull() {
        assertThrows(IllegalArgumentException::class.java) {
            FractionalRank.between("a1", "a1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            FractionalRank.between("a2", "a1")
        }
        assertThat(FractionalRank.tryBetweenOrNull("a1", "a1")).isNull()
        assertThat(FractionalRank.tryBetweenOrNull("a2", "a1")).isNull()
    }

    @Test
    fun givenInvalidRankStrings_whenIsValidCalled_thenRejectsThem() {
        assertThat(FractionalRank.isValid("")).isFalse()
        assertThat(FractionalRank.isValid("a 0")).isFalse()
        assertThat(FractionalRank.isValid("a".repeat(FractionalRank.MAX_CONTRACT_LENGTH + 1))).isFalse()
        assertThat(FractionalRank.isValid("1")).isFalse()
        assertThat(FractionalRank.isValid("b0")).isFalse()
        assertThat(FractionalRank.isValid("a00")).isFalse()
        assertThat(FractionalRank.isValid("a-0")).isFalse()
        assertThat(FractionalRank.isValid("A00000000000000000000000000")).isFalse()

        assertThat(FractionalRank.isValid("a0")).isTrue()
        assertThat(FractionalRank.isValid("Zz")).isTrue()
        assertThat(FractionalRank.isValid("b00")).isTrue()
        assertThat(FractionalRank.isValid("a0V")).isTrue()
    }

    @Test
    fun givenBloatedOrCollidingSlice_whenRebalanceSliceCalled_thenShortensAndStaysBounded() {
        val prev = "a0"
        var bloated = "a1"
        while (bloated.length <= FractionalRank.MAX_RANK_LENGTH) {
            bloated = FractionalRank.between(prev, bloated)
        }

        val shortened = FractionalRank.rebalanceSlice(listOf("a0", bloated, "a5"), count = 3)
        assertThat(shortened).hasSize(3)
        assertThat(shortened.first()).isEqualTo("a0")
        assertThat(shortened.last()).isEqualTo("a5")
        assertThat(shortened[1]).isGreaterThan("a0")
        assertThat(shortened[1]).isLessThan("a5")
        assertThat(shortened.all { it.length <= FractionalRank.MAX_RANK_LENGTH }).isTrue()

        val tied = FractionalRank.rebalanceSlice(listOf("a5", "a5", "a5"), count = 3)
        assertThat(tied).hasSize(3)
        assertThat(tied[0]).isEqualTo("a5")
        assertThat(tied[0]).isLessThan(tied[1])
        assertThat(tied[1]).isLessThan(tied[2])
        assertThat(tied.last()).isLessThan("a6")
    }
}
