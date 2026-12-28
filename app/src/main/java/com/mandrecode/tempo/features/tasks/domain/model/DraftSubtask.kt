package com.mandrecode.tempo.features.tasks.domain.model

import com.mandrecode.tempo.core.domain.model.Priority
import kotlinx.datetime.LocalDateTime

/**
 * In-memory subtask payload captured while creating a new parent task that has not been persisted
 * yet. Pure Kotlin domain model with no Android or persistence dependencies.
 */
data class DraftSubtask(
    val title: String,
    val description: String = "",
    val priority: Priority? = null,
    val reminderDate: LocalDateTime? = null,
    val isCompleted: Boolean = false,
    val pendingAttachments: List<TaskAttachment> = emptyList(),
)
