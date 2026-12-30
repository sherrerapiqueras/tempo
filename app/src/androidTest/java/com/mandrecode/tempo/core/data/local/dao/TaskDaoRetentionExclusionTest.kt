package com.mandrecode.tempo.core.data.local.dao

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.SyncedCategoryMembershipEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.local.InMemoryTempoDatabaseRule
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TaskDaoRetentionExclusionTest {
    @get:Rule
    val databaseRule = InMemoryTempoDatabaseRule()

    private val taskDao get() = databaseRule.database.taskDao()
    private val categoryDao get() = databaseRule.database.categoryDao()
    private val membershipDao get() = databaseRule.database.syncedCategoryMembershipDao()

    @Test
    fun getCompletedTopLevelTaskIdsAtOrBefore_excludesSharedCategories() =
        runTest {
            val privateCategoryId =
                categoryDao.insertCategory(
                    CategoryEntity(
                        name = "Private",
                        uid = "cat-private-retention",
                    ),
                )
            val sharedCategoryId =
                categoryDao.insertCategory(
                    CategoryEntity(
                        name = "Shared",
                        uid = "cat-shared-retention",
                    ),
                )
            membershipDao.upsertAll(
                listOf(
                    SyncedCategoryMembershipEntity(
                        categoryUid = "cat-shared-retention",
                        role = "EDITOR",
                        joinedAt = "2026-01-01T00:00:00Z",
                    ),
                ),
            )
            val oldCompletedAt = LocalDateTime(2025, 1, 1, 10, 0)
            val privateTaskId =
                taskDao.insertTask(
                    TaskEntity(
                        categoryId = privateCategoryId,
                        title = "Private done",
                        description = "",
                        isCompleted = true,
                        completedAt = oldCompletedAt,
                    ),
                )
            val sharedTaskId =
                taskDao.insertTask(
                    TaskEntity(
                        categoryId = sharedCategoryId,
                        title = "Shared done",
                        description = "",
                        isCompleted = true,
                        completedAt = oldCompletedAt,
                    ),
                )

            val cutoff = LocalDateTime(2026, 1, 1, 0, 0).toString()
            val eligibleIds = taskDao.getCompletedTopLevelTaskIdsAtOrBefore(cutoff)

            assertThat(eligibleIds).contains(privateTaskId)
            assertThat(eligibleIds).doesNotContain(sharedTaskId)
        }
}
