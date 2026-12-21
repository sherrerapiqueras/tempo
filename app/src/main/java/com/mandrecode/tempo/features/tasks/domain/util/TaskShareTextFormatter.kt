package com.mandrecode.tempo.features.tasks.domain.util

import com.mandrecode.tempo.features.tasks.domain.model.Task

/**
 * Plain-text payload prepared for sharing a task via the Android share sheet (#597).
 */
data class TaskSharePayload(
    val subject: String,
    val text: String,
)

/**
 * Formats a task's live title, optional description, and ordered subtasks into a minimal
 * human-readable plain-text representation (no metadata or file attachments).
 */
object TaskShareTextFormatter {
    /**
     * Returns a [TaskSharePayload] when [title] contains non-whitespace characters, or `null`
     * when [title] is blank.
     */
    fun format(
        title: String,
        description: String,
        subtasks: List<Task> = emptyList(),
    ): TaskSharePayload? {
        val trimmedTitle = title.trim()
        if (trimmedTitle.isEmpty()) return null

        val sections =
            buildList {
                add(trimmedTitle)
                val trimmedDescription = description.trim()
                if (trimmedDescription.isNotEmpty()) {
                    add(trimmedDescription)
                }
                val checklist =
                    subtasks
                        .mapNotNull { subtask ->
                            val subtaskTitle = subtask.title.trim()
                            if (subtaskTitle.isEmpty()) {
                                null
                            } else {
                                val marker = if (subtask.isCompleted) "x" else " "
                                "- [$marker] $subtaskTitle"
                            }
                        }.joinToString(separator = "\n")
                if (checklist.isNotEmpty()) {
                    add(checklist)
                }
            }

        return TaskSharePayload(
            subject = trimmedTitle,
            text = sections.joinToString(separator = "\n\n"),
        )
    }
}
