package com.mandrecode.tempo.features.tasks.domain.usecase

import com.mandrecode.tempo.core.domain.model.ScheduleResult
import com.mandrecode.tempo.core.domain.util.FractionalRank
import com.mandrecode.tempo.core.domain.util.TitleDescriptionValidationResult
import com.mandrecode.tempo.core.domain.util.ValidationUtils
import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.model.DraftSubtask
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.model.TaskAttachment
import com.mandrecode.tempo.features.tasks.domain.repository.TaskAttachmentRepository
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import com.mandrecode.tempo.features.tasks.domain.scheduler.TaskReminderScheduler
import com.mandrecode.tempo.features.tasks.domain.util.TaskReminderDateUtil
import jakarta.inject.Inject
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/**
 * Creates a top-level task together with any in-memory draft subtasks and their pending
 * attachments inside a single Room transaction, then schedules reminders outside the transaction.
 */
class CreateTaskWithSubtasksUseCase
    @Inject
    constructor(
        private val taskRepository: TaskRepository,
        private val taskAttachmentRepository: TaskAttachmentRepository,
        private val taskReminderScheduler: TaskReminderScheduler,
        private val clock: Clock,
        private val categorySharingRepository: CategorySharingRepository,
    ) {
        sealed class Result {
            data class Success(
                val parentTaskId: Long,
                val scheduleResult: ScheduleResult,
                val reminderAdvanced: Boolean = false,
                val pastReminderWontFire: Boolean = false,
            ) : Result()

            data class ValidationError(
                val type: CreateTaskUseCase.ValidationErrorType,
            ) : Result()

            data object Forbidden : Result()
        }

        suspend operator fun invoke(
            parentTask: Task,
            parentPendingAttachments: List<TaskAttachment>,
            draftSubtasks: List<DraftSubtask>,
        ): Result {
            val role = categorySharingRepository.getRoleForCategoryId(parentTask.categoryId)
            val trimmedParent =
                parentTask.copy(
                    title = parentTask.title.trim(),
                    description = parentTask.description.trim(),
                    parentTaskId = null,
                )
            val trimmedSubtasks =
                draftSubtasks.map { it.copy(title = it.title.trim(), description = it.description.trim()) }
            val validationError = validateInputs(trimmedParent, trimmedSubtasks)
            return when {
                role != null && !role.canWriteChildren -> Result.Forbidden
                validationError != null -> Result.ValidationError(validationError)
                else -> insertAndSchedule(trimmedParent, parentPendingAttachments, trimmedSubtasks)
            }
        }

        private suspend fun insertAndSchedule(
            trimmedParent: Task,
            parentPendingAttachments: List<TaskAttachment>,
            trimmedSubtasks: List<DraftSubtask>,
        ): Result {
            val adjustedParent = TaskReminderDateUtil.advanceReminderIfNeeded(trimmedParent)
            val now = clock.now().toLocalDateTime(TimeZone.currentSystemDefault())
            val (savedParent, savedSubtasks) =
                persistTree(adjustedParent, parentPendingAttachments, trimmedSubtasks, now)

            // Reminder scheduling runs outside the Room transaction so DB rollback never leaves
            // orphaned alarms and scheduler latency does not hold a database write lock.
            return Result.Success(
                parentTaskId = savedParent.id,
                scheduleResult = scheduleSavedReminders(savedParent, savedSubtasks),
                reminderAdvanced = adjustedParent.reminderDate != trimmedParent.reminderDate,
                pastReminderWontFire = TaskReminderDateUtil.isPastReminderThatWontFire(trimmedParent),
            )
        }

        private suspend fun persistTree(
            parent: Task,
            parentPendingAttachments: List<TaskAttachment>,
            subtasks: List<DraftSubtask>,
            now: LocalDateTime,
        ): Pair<Task, List<Task>> =
            taskRepository.runInTransaction {
                val maxRank = taskRepository.getMaxRank(parent.categoryId)
                val parentToInsert = parent.copy(rank = FractionalRank.after(maxRank))
                val parentId = taskRepository.insertTask(parentToInsert)
                if (parentPendingAttachments.isNotEmpty()) {
                    taskAttachmentRepository.attach(parentPendingAttachments, parentId)
                }

                val subtaskRanks = FractionalRank.generateNKeys(subtasks.size)
                val persistedSubtasks =
                    subtasks.mapIndexed { index, draft ->
                        val raw =
                            Task(
                                title = draft.title,
                                description = draft.description,
                                categoryId = parentToInsert.categoryId,
                                priority = draft.priority,
                                reminderDate = draft.reminderDate,
                                isCompleted = draft.isCompleted,
                                completedAt = if (draft.isCompleted) now else null,
                                parentTaskId = parentId,
                                sectionId = null,
                                rank = subtaskRanks[index],
                            )
                        val adjusted = if (raw.isCompleted) raw else TaskReminderDateUtil.advanceReminderIfNeeded(raw)
                        val subtaskId = taskRepository.insertTask(adjusted)
                        if (draft.pendingAttachments.isNotEmpty()) {
                            taskAttachmentRepository.attach(draft.pendingAttachments, subtaskId)
                        }
                        adjusted.copy(id = subtaskId)
                    }
                parentToInsert.copy(id = parentId) to persistedSubtasks
            }

        private fun scheduleSavedReminders(
            parent: Task,
            subtasks: List<Task>,
        ): ScheduleResult {
            val parentResult =
                if (parent.reminderDate != null && !parent.isCompleted) {
                    taskReminderScheduler.schedule(parent)
                } else {
                    ScheduleResult.Skipped
                }
            var firstSubtaskResult: ScheduleResult = ScheduleResult.Skipped
            subtasks
                .filter { it.reminderDate != null && !it.isCompleted }
                .forEach { subtask ->
                    val result = taskReminderScheduler.schedule(subtask)
                    if (firstSubtaskResult is ScheduleResult.Skipped && result !is ScheduleResult.Skipped) {
                        firstSubtaskResult = result
                    }
                }
            return if (parentResult is ScheduleResult.Skipped) firstSubtaskResult else parentResult
        }

        private fun validateInputs(
            parent: Task,
            subtasks: List<DraftSubtask>,
        ): CreateTaskUseCase.ValidationErrorType? =
            validate(parent.title, parent.description)
                ?: subtasks.firstNotNullOfOrNull { validate(it.title, it.description) }

        private fun validate(
            title: String,
            description: String,
        ): CreateTaskUseCase.ValidationErrorType? =
            when (ValidationUtils.validateTitleAndDescription(title, description)) {
                TitleDescriptionValidationResult.TitleEmpty -> {
                    CreateTaskUseCase.ValidationErrorType.TITLE_EMPTY
                }

                TitleDescriptionValidationResult.TitleTooLong -> {
                    CreateTaskUseCase.ValidationErrorType.TITLE_TOO_LONG
                }

                TitleDescriptionValidationResult.DescriptionTooLong -> {
                    CreateTaskUseCase.ValidationErrorType.DESCRIPTION_TOO_LONG
                }

                TitleDescriptionValidationResult.Valid -> {
                    null
                }
            }
    }
