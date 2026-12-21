package com.mandrecode.tempo.backend.features.health.dto

import kotlinx.serialization.Serializable

@Serializable
data class HealthResponse(
    val status: String,
)
