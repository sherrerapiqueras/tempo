package com.mandrecode.tempo.infrastructure.reminders.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.annotation.VisibleForTesting
import com.mandrecode.tempo.features.sharing.domain.model.CategoryRole
import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import com.mandrecode.tempo.features.tasks.domain.usecase.ToggleTaskCompletionUseCase
import com.mandrecode.tempo.infrastructure.receivers.launchReceiverWork
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.LocalDateTime
import javax.inject.Inject

@AndroidEntryPoint
class MarkAsCompletedReceiver : BroadcastReceiver() {
    @Inject
    lateinit var taskRepository: TaskRepository

    @Inject
    lateinit var toggleTaskCompletionUseCase: ToggleTaskCompletionUseCase

    @Inject
    lateinit var categorySharingRepository: CategorySharingRepository

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val taskId = intent.getLongExtra(TaskReminderReceiver.EXTRA_TASK_ID, 0)
        if (taskId != 0L) {
            val originalReminderDate =
                intent
                    .getStringExtra(EXTRA_ORIGINAL_REMINDER_DATE)
                    ?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
            launchReceiverWork(Dispatchers.IO, "MarkAsCompletedReceiver") {
                completeTaskIfAllowed(taskId, originalReminderDate)
            }
        }
    }

    @VisibleForTesting
    internal suspend fun completeTaskIfAllowed(
        taskId: Long,
        originalReminderDate: LocalDateTime?,
    ): Boolean {
        val task = taskRepository.getTaskById(taskId)
        val role = task?.let { categorySharingRepository.getRoleForCategoryId(it.categoryId) }
        return if (task == null || task.isCompleted || role == CategoryRole.VIEWER) {
            false
        } else {
            // For periodic tasks, TaskReminderReceiver already advanced
            // reminderDate to the next occurrence. Restore the original
            // so the use case computes the correct next instance date.
            val taskToComplete =
                if (originalReminderDate != null && task.periodicity != null) {
                    task.copy(reminderDate = originalReminderDate)
                } else {
                    task
                }
            toggleTaskCompletionUseCase(taskToComplete)
            true
        }
    }

    companion object {
        const val EXTRA_ORIGINAL_REMINDER_DATE = "ORIGINAL_REMINDER_DATE"
    }
}
