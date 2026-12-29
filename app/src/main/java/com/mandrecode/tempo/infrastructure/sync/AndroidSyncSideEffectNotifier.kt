package com.mandrecode.tempo.infrastructure.sync

import com.mandrecode.tempo.core.data.local.dao.TaskDao
import com.mandrecode.tempo.features.sync.data.engine.SyncPostCommitEffects
import com.mandrecode.tempo.features.sync.data.engine.SyncSideEffectNotifier
import com.mandrecode.tempo.features.tasks.data.mapper.toDomain
import com.mandrecode.tempo.features.tasks.domain.scheduler.TaskReminderScheduler
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Updates reminder alarms and notifications strictly after a sync Room transaction commits (#294).
 * Today widgets observe Room directly via `TodayWidgetUpdater`, so committed table changes trigger
 * redraws automatically without coupling sync to Glance.
 */
@Singleton
class AndroidSyncSideEffectNotifier
    @Inject
    constructor(
        private val taskDao: TaskDao,
        private val taskReminderScheduler: TaskReminderScheduler,
    ) : SyncSideEffectNotifier {
        override suspend fun onLocalDataChanged(effects: SyncPostCommitEffects) {
            for (deleted in effects.deletedTasks) {
                runSafely {
                    if (deleted.reminderDate != null) {
                        taskReminderScheduler.cancel(deleted)
                    }
                    taskReminderScheduler.dismissNotification(deleted.id)
                }
            }
            if (effects.upsertedTaskIds.isEmpty()) return
            val upsertedTasks =
                effects.upsertedTaskIds
                    .toList()
                    .chunked(SQLITE_IN_CLAUSE_CHUNK_SIZE)
                    .flatMap { chunk -> taskDao.getTasksByIds(chunk) }
                    .map { it.toDomain() }
            for (task in upsertedTasks) {
                runSafely {
                    if (task.reminderDate != null && !task.isCompleted) {
                        taskReminderScheduler.schedule(task)
                    } else {
                        taskReminderScheduler.cancel(task)
                        taskReminderScheduler.dismissNotification(task.id)
                    }
                }
            }
        }

        private inline fun runSafely(block: () -> Unit) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught") _: Exception,
            ) {
                // Best-effort AlarmManager / NotificationManager updates must never fail sync.
            }
        }

        private companion object {
            const val SQLITE_IN_CLAUSE_CHUNK_SIZE = 500
        }
    }
