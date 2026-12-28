package com.mandrecode.tempo.features.routines.domain.usecase

import androidx.annotation.StringRes
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.domain.model.DayOfWeek
import com.mandrecode.tempo.core.domain.model.ScheduleResult
import com.mandrecode.tempo.core.domain.util.TitleDescriptionValidationResult
import com.mandrecode.tempo.core.domain.util.ValidationResult
import com.mandrecode.tempo.core.domain.util.ValidationUtils
import com.mandrecode.tempo.features.routines.domain.model.DraftHabit
import com.mandrecode.tempo.features.routines.domain.model.Habit
import com.mandrecode.tempo.features.routines.domain.model.HabitChain
import com.mandrecode.tempo.features.routines.domain.model.HabitType
import com.mandrecode.tempo.features.routines.domain.repository.HabitChainRepository
import com.mandrecode.tempo.features.routines.domain.repository.HabitRepository
import com.mandrecode.tempo.features.routines.domain.scheduler.HabitReminderScheduler
import com.mandrecode.tempo.features.routines.domain.util.HabitReminderDateUtil
import jakarta.inject.Inject
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

class CreateOrUpdateHabitChainUseCase
    @Inject
    constructor(
        private val habitRepository: HabitRepository,
        private val habitChainRepository: HabitChainRepository,
        private val habitReminderScheduler: HabitReminderScheduler,
    ) {
        sealed interface ChainMember {
            data class Existing(
                val habitId: Long,
            ) : ChainMember

            data class Draft(
                val draft: DraftHabit,
            ) : ChainMember
        }

        data class Params(
            val title: String,
            val description: String,
            val habitIds: List<Long> = emptyList(),
            val colorKey: String?,
            val icon: String?,
            val reminderDate: LocalDateTime?,
            val repeatDays: Set<DayOfWeek>?,
            val editingHabitChain: HabitChain?,
            val members: List<ChainMember> = habitIds.map { ChainMember.Existing(it) },
        )

        sealed class Result {
            data class Success(
                @StringRes val messageResId: Int,
                val reminderAdvanced: Boolean = false,
                val chain: HabitChain? = null,
            ) : Result()

            data class ValidationError(
                val type: ValidationErrorType,
            ) : Result()
        }

        enum class ValidationErrorType {
            TITLE_EMPTY,
            TITLE_TOO_LONG,
            DESCRIPTION_TOO_LONG,
            TOO_MANY_HABITS,
            QUIT_HABITS_NOT_ALLOWED,
            HABIT_ALREADY_IN_CHAIN,
        }

        private data class PersistedChainResult(
            val chain: HabitChain,
            val reminderAdvanced: Boolean,
        )

        @OptIn(ExperimentalTime::class)
        suspend operator fun invoke(params: Params): Result {
            val trimmedTitle = params.title.trim()
            val trimmedDescription = params.description.trim()
            val resolvedMembers = params.members.ifEmpty { params.habitIds.map(ChainMember::Existing) }

            val preValidationError = validateParamsAndDrafts(trimmedTitle, trimmedDescription, resolvedMembers)
            if (preValidationError != null) {
                return Result.ValidationError(preValidationError)
            }

            // Validate quit-habit invariant BEFORE any side effects so a violating call
            // never inserts drafts or clears the user's existing habit reminders.
            val existingIds =
                resolvedMembers
                    .filterIsInstance<ChainMember.Existing>()
                    .map { it.habitId }
            val existingHabits =
                if (existingIds.isNotEmpty()) {
                    habitRepository.getHabitsByIds(existingIds)
                } else {
                    emptyList()
                }
            if (existingHabits.any { it.habitType == HabitType.QUIT }) {
                return Result.ValidationError(ValidationErrorType.QUIT_HABITS_NOT_ALLOWED)
            }
            if (hasHabitInAnotherChain(existingIds, params.editingHabitChain)) {
                return Result.ValidationError(ValidationErrorType.HABIT_ALREADY_IN_CHAIN)
            }

            val createdDate = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
            val persisted =
                habitChainRepository.runInTransaction {
                    persistChainInTransaction(
                        params = params,
                        trimmedTitle = trimmedTitle,
                        trimmedDescription = trimmedDescription,
                        resolvedMembers = resolvedMembers,
                        existingIds = existingIds,
                        createdDate = createdDate,
                    )
                }

            // Perform Android AlarmManager IPC strictly outside the Room transaction.
            existingHabits.forEach { habit ->
                habitReminderScheduler.cancelHabit(habit)
            }
            val isEditing = params.editingHabitChain != null
            if (params.editingHabitChain != null) {
                habitReminderScheduler.cancelHabitChain(params.editingHabitChain)
            }
            val scheduleResult =
                if (persisted.chain.periodicReminder != null) {
                    habitReminderScheduler.scheduleHabitChain(persisted.chain)
                } else {
                    ScheduleResult.Skipped
                }

            val messageResId =
                resolveMessageResId(
                    isEditing = isEditing,
                    scheduleResult = scheduleResult,
                    reminderAdvanced = persisted.reminderAdvanced,
                )
            return Result.Success(
                messageResId = messageResId,
                reminderAdvanced = persisted.reminderAdvanced,
                chain = persisted.chain,
            )
        }

        private suspend fun hasHabitInAnotherChain(
            existingIds: List<Long>,
            editingChain: HabitChain?,
        ): Boolean {
            val previousHabitIds = editingChain?.habitIds?.toSet().orEmpty()
            val newlyLinkedIds = existingIds.filterNot { it in previousHabitIds }
            return newlyLinkedIds.any { habitId ->
                habitChainRepository.getChainsForHabit(habitId).any { it.id != editingChain?.id }
            }
        }

        private fun validateParamsAndDrafts(
            trimmedTitle: String,
            trimmedDescription: String,
            resolvedMembers: List<ChainMember>,
        ): ValidationErrorType? {
            val draftError =
                resolvedMembers
                    .filterIsInstance<ChainMember.Draft>()
                    .firstNotNullOfOrNull { member ->
                        if (member.draft.habitType == HabitType.QUIT) {
                            ValidationErrorType.QUIT_HABITS_NOT_ALLOWED
                        } else {
                            validateTitleDescription(
                                member.draft.title.trim(),
                                member.draft.description.trim(),
                            )
                        }
                    }
            val chainError = validateTitleDescription(trimmedTitle, trimmedDescription)
            return when {
                chainError != null -> {
                    chainError
                }

                ValidationUtils.validateHabitChainSize(resolvedMembers.size) is ValidationResult.TooManyItems -> {
                    ValidationErrorType.TOO_MANY_HABITS
                }

                else -> {
                    draftError
                }
            }
        }

        private fun validateTitleDescription(
            trimmedTitle: String,
            trimmedDescription: String,
        ): ValidationErrorType? =
            when (ValidationUtils.validateTitleAndDescription(trimmedTitle, trimmedDescription)) {
                TitleDescriptionValidationResult.TitleEmpty -> ValidationErrorType.TITLE_EMPTY
                TitleDescriptionValidationResult.TitleTooLong -> ValidationErrorType.TITLE_TOO_LONG
                TitleDescriptionValidationResult.DescriptionTooLong -> ValidationErrorType.DESCRIPTION_TOO_LONG
                TitleDescriptionValidationResult.Valid -> null
            }

        private suspend fun resolveAndInsertMemberIds(
            resolvedMembers: List<ChainMember>,
            colorKey: String?,
            createdDate: LocalDateTime,
        ): List<Long> =
            resolvedMembers.map { member ->
                when (member) {
                    is ChainMember.Existing -> {
                        member.habitId
                    }

                    is ChainMember.Draft -> {
                        habitRepository.insertHabit(
                            Habit(
                                title = member.draft.title.trim(),
                                description = member.draft.description.trim(),
                                colorKey = colorKey,
                                icon = member.draft.icon,
                                reminderDate = null,
                                habitType = HabitType.BUILD,
                                createdDate = createdDate,
                                repeatDays = null,
                            ),
                        )
                    }
                }
            }

        private suspend fun persistChainInTransaction(
            params: Params,
            trimmedTitle: String,
            trimmedDescription: String,
            resolvedMembers: List<ChainMember>,
            existingIds: List<Long>,
            createdDate: LocalDateTime,
        ): PersistedChainResult {
            val finalHabitIds = resolveAndInsertMemberIds(resolvedMembers, params.colorKey, createdDate)
            if (existingIds.isNotEmpty()) habitRepository.clearRemindersForHabits(existingIds)
            if (finalHabitIds.isNotEmpty()) habitRepository.updateHabitsColorKey(finalHabitIds, params.colorKey)

            val baseChain =
                params.editingHabitChain?.copy(
                    title = trimmedTitle,
                    description = trimmedDescription,
                    colorKey = params.colorKey,
                    icon = params.icon,
                    habitIds = finalHabitIds,
                    periodicReminder = params.reminderDate,
                    repeatDays = params.repeatDays,
                ) ?: HabitChain(
                    title = trimmedTitle,
                    description = trimmedDescription,
                    colorKey = params.colorKey,
                    icon = params.icon,
                    habitIds = finalHabitIds,
                    periodicReminder = params.reminderDate,
                    repeatDays = params.repeatDays,
                    createdDate = createdDate,
                )

            val advancedReminder =
                HabitReminderDateUtil.advanceReminderIfNeeded(
                    baseChain.periodicReminder,
                    baseChain.repeatDays,
                )
            val adjustedChain = baseChain.copy(periodicReminder = advancedReminder)
            val persistedChain =
                if (params.editingHabitChain != null) {
                    habitChainRepository.updateHabitChain(adjustedChain)
                    adjustedChain
                } else {
                    adjustedChain.copy(id = habitChainRepository.insertHabitChain(adjustedChain))
                }
            return PersistedChainResult(
                chain = persistedChain,
                reminderAdvanced = advancedReminder != baseChain.periodicReminder,
            )
        }

        private fun resolveMessageResId(
            isEditing: Boolean,
            scheduleResult: ScheduleResult,
            reminderAdvanced: Boolean,
        ): Int =
            when {
                scheduleResult is ScheduleResult.PermissionError -> {
                    R.string.msg_permission_needed
                }

                scheduleResult is ScheduleResult.Failure -> {
                    if (isEditing) {
                        R.string.msg_habit_chain_update_failed_scheduling
                    } else {
                        R.string.msg_habit_chain_create_failed_scheduling
                    }
                }

                reminderAdvanced -> {
                    if (isEditing) {
                        R.string.msg_habit_chain_updated_reminder_advanced
                    } else {
                        R.string.msg_habit_chain_created_reminder_advanced
                    }
                }

                else -> {
                    if (isEditing) {
                        R.string.msg_habit_chain_updated_success
                    } else {
                        R.string.msg_habit_chain_created_success
                    }
                }
            }
    }
