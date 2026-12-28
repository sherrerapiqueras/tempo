package com.mandrecode.tempo.features.routines.domain.model

/**
 * Pure-Kotlin representation of an unsaved habit drafted inside a new habit chain
 * before the chain itself is persisted.
 */
data class DraftHabit(
    val title: String,
    val description: String = "",
    val icon: String? = null,
    val habitType: HabitType = HabitType.BUILD,
)
