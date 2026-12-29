package com.mandrecode.tempo.core.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import kotlinx.coroutines.flow.Flow

@Dao
@Suppress("TooManyFunctions")
interface TaskSectionDao {
    @Query("SELECT * FROM task_sections ORDER BY categoryId ASC, rank ASC, uid ASC")
    fun getAllSections(): Flow<List<TaskSectionEntity>>

    @Query("SELECT * FROM task_sections WHERE categoryId = :categoryId ORDER BY rank ASC, uid ASC")
    suspend fun getSectionsByCategorySync(categoryId: Long): List<TaskSectionEntity>

    @Query("SELECT * FROM task_sections WHERE id = :id")
    suspend fun getSectionById(id: Long): TaskSectionEntity?

    @Query("SELECT * FROM task_sections WHERE uid = :uid")
    suspend fun getSectionByUid(uid: String): TaskSectionEntity?

    @Query("SELECT * FROM task_sections WHERE uid IN (:uids)")
    suspend fun getSectionsByUids(uids: List<String>): List<TaskSectionEntity>

    @Query("SELECT * FROM task_sections WHERE id IN (:ids)")
    suspend fun getSectionsByIds(ids: List<Long>): List<TaskSectionEntity>

    @Query("SELECT MAX(rank) FROM task_sections WHERE categoryId = :categoryId")
    suspend fun getMaxRank(categoryId: Long): String?

    @Insert
    suspend fun insertSection(section: TaskSectionEntity): Long

    @Insert
    suspend fun insertSections(sections: List<TaskSectionEntity>): List<Long>

    @Update
    suspend fun updateSection(section: TaskSectionEntity)

    @Query("UPDATE task_sections SET name = :name WHERE id = :id")
    suspend fun renameSection(
        id: Long,
        name: String,
    )

    @Query("UPDATE task_sections SET rank = :rank WHERE id = :id")
    suspend fun updateRank(
        id: Long,
        rank: String,
    )

    @Delete
    suspend fun deleteSection(section: TaskSectionEntity)

    @Query("DELETE FROM task_sections WHERE uid = :uid")
    suspend fun deleteSectionByUid(uid: String)

    @Query("DELETE FROM task_sections WHERE categoryId = :categoryId")
    suspend fun deleteSectionsByCategory(categoryId: Long)

    /** Every section, for backups. */
    @Query("SELECT * FROM task_sections ORDER BY id ASC")
    suspend fun getAllSectionsSync(): List<TaskSectionEntity>

    @Query("DELETE FROM task_sections")
    suspend fun deleteAll()
}
