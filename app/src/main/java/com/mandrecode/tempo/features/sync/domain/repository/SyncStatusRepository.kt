package com.mandrecode.tempo.features.sync.domain.repository

import com.mandrecode.tempo.features.sync.domain.model.SyncStatusSnapshot
import kotlinx.coroutines.flow.StateFlow

/** Exposes non-blocking observable sync health for the Settings UI (#294, #295). */
interface SyncStatusRepository {
    val status: StateFlow<SyncStatusSnapshot>
}
