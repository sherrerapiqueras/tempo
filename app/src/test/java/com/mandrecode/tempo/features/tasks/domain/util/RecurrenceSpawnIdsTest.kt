package com.mandrecode.tempo.features.tasks.domain.util

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.UNSET_UID
import org.junit.Test

class RecurrenceSpawnIdsTest {
    @Test
    fun givenSameSourceAndEpoch_whenNextOccurrenceUidCalled_thenIsDeterministic() {
        val sourceUid = "550e8400-e29b-41d4-a716-446655440000"

        val first = RecurrenceSpawnIds.nextOccurrenceUid(sourceUid, spawnEpoch = 0)
        val second = RecurrenceSpawnIds.nextOccurrenceUid(sourceUid, spawnEpoch = 0)

        assertThat(first).isEqualTo(second)
        assertThat(first).isNotEqualTo(sourceUid)
        assertThat(first[14]).isEqualTo('5')
    }

    @Test
    fun givenDifferentEpochs_whenNextOccurrenceUidCalled_thenProducesDistinctUids() {
        val sourceUid = "550e8400-e29b-41d4-a716-446655440000"

        val epoch0 = RecurrenceSpawnIds.nextOccurrenceUid(sourceUid, spawnEpoch = 0)
        val epoch1 = RecurrenceSpawnIds.nextOccurrenceUid(sourceUid, spawnEpoch = 1)

        assertThat(epoch0).isNotEqualTo(epoch1)
    }

    @Test
    fun givenBlankSourceUid_whenNextOccurrenceOrSubtaskUidCalled_thenReturnsUnsetUid() {
        assertThat(RecurrenceSpawnIds.nextOccurrenceUid("", 0)).isEqualTo(UNSET_UID)
        assertThat(RecurrenceSpawnIds.clonedSubtaskUid("", "sub-1")).isEqualTo(UNSET_UID)
        assertThat(RecurrenceSpawnIds.clonedSubtaskUid("next-1", "")).isEqualTo(UNSET_UID)
    }

    @Test
    fun givenSameNextInstanceAndSubtask_whenClonedSubtaskUidCalled_thenIsDeterministicAndDistinctPerSubtask() {
        val nextUid = RecurrenceSpawnIds.nextOccurrenceUid("550e8400-e29b-41d4-a716-446655440000", 0)
        val subA = "11111111-1111-4111-8111-111111111111"
        val subB = "22222222-2222-4222-8222-222222222222"

        assertThat(RecurrenceSpawnIds.clonedSubtaskUid(nextUid, subA))
            .isEqualTo(RecurrenceSpawnIds.clonedSubtaskUid(nextUid, subA))
        assertThat(RecurrenceSpawnIds.clonedSubtaskUid(nextUid, subA))
            .isNotEqualTo(RecurrenceSpawnIds.clonedSubtaskUid(nextUid, subB))
    }
}
