package com.mandrecode.tempo.features.sync.data.mapper

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.sync.domain.model.SyncEntityType
import org.junit.Test

class SyncEntityTypeMapperTest {
    @Test
    fun givenV2RoomTables_whenMapped_thenReturnsMatchingEntityTypes() {
        assertThat(SyncEntityTypeMapper.fromRoomTable("categories")).isEqualTo(SyncEntityType.CATEGORY)
        assertThat(SyncEntityTypeMapper.fromRoomTable("task_sections")).isEqualTo(SyncEntityType.TASK_SECTION)
        assertThat(SyncEntityTypeMapper.fromRoomTable("tasks")).isEqualTo(SyncEntityType.TASK)
    }

    @Test
    fun givenNonV2RoomTables_whenMapped_thenReturnsNull() {
        listOf("habits", "habit_chains", "task_attachments", "focus_sessions", "unknown").forEach { table ->
            assertThat(SyncEntityTypeMapper.fromRoomTable(table)).isNull()
        }
    }

    @Test
    fun givenEntityTypes_whenMappedToRoomTable_thenOnlyV2ReturnTableNames() {
        assertThat(SyncEntityTypeMapper.toRoomTable(SyncEntityType.CATEGORY)).isEqualTo("categories")
        assertThat(SyncEntityTypeMapper.toRoomTable(SyncEntityType.TASK_SECTION)).isEqualTo("task_sections")
        assertThat(SyncEntityTypeMapper.toRoomTable(SyncEntityType.TASK)).isEqualTo("tasks")
        SyncEntityType.entries.filterNot { it.isSupportedInV2 }.forEach { type ->
            assertThat(SyncEntityTypeMapper.toRoomTable(type)).isNull()
            assertThat(SyncEntityTypeMapper.toRoomTable(type.name)).isNull()
        }
    }
}
