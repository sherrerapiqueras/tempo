package com.mandrecode.tempo.infrastructure.sync

import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.local.dao.TaskDao
import com.mandrecode.tempo.features.sync.data.engine.SyncPostCommitEffects
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.scheduler.TaskReminderScheduler
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import org.junit.Test

class AndroidSyncSideEffectNotifierTest {
    private val taskDao = mockk<TaskDao>(relaxed = true)
    private val scheduler = mockk<TaskReminderScheduler>(relaxed = true)
    private val notifier = AndroidSyncSideEffectNotifier(taskDao, scheduler)

    @Test
    fun givenUpsertedAndDeletedTasks_whenNotified_thenSchedulesActiveCancelsCompletedAndDeleted() =
        runTest {
            val activeReminder = LocalDateTime(2026, 12, 30, 9, 0)
            val deletedReminded =
                Task(id = 1L, title = "Gone", description = "", categoryId = 1L, reminderDate = activeReminder)
            val activeEntity =
                TaskEntity(
                    id = 2L,
                    title = "Active",
                    description = "",
                    categoryId = 1L,
                    reminderDate = activeReminder,
                    isCompleted = false,
                )
            val completedEntity =
                TaskEntity(
                    id = 3L,
                    title = "Done",
                    description = "",
                    categoryId = 1L,
                    reminderDate = activeReminder,
                    isCompleted = true,
                )
            coEvery { taskDao.getTasksByIds(listOf(2L, 3L)) } returns listOf(activeEntity, completedEntity)

            notifier.onLocalDataChanged(
                SyncPostCommitEffects(
                    upsertedTaskIds = setOf(2L, 3L),
                    deletedTasks = listOf(deletedReminded),
                ),
            )

            verify(exactly = 1) { scheduler.cancel(deletedReminded) }
            verify(exactly = 1) { scheduler.dismissNotification(1L) }
            verify(exactly = 1) { scheduler.schedule(match { it.id == 2L }) }
            verify(exactly = 1) { scheduler.cancel(match { it.id == 3L }) }
            verify(exactly = 1) { scheduler.dismissNotification(3L) }
        }

    @Test
    fun givenSchedulerThrows_whenNotified_thenSwallowsNonCancellationErrors() =
        runTest {
            val deleted =
                Task(
                    id = 9L,
                    title = "Gone",
                    description = "",
                    categoryId = 1L,
                    reminderDate = LocalDateTime(2026, 12, 30, 9, 0),
                )
            every { scheduler.cancel(any()) } throws IllegalStateException("alarm error")

            notifier.onLocalDataChanged(SyncPostCommitEffects(deletedTasks = listOf(deleted)))

            verify(exactly = 1) { scheduler.cancel(deleted) }
        }
}
