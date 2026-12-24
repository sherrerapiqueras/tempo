package com.mandrecode.tempo.features.cloud.domain.model

/**
 * Availability of end-to-end encrypted device-transfer protection for cloud secrets (#291).
 */
enum class TransferProtectionStatus {
    /** Block Store is available and supports E2EE cloud backup (device lock configured). */
    E2EE_CLOUD_AVAILABLE,

    /** Block Store is available, but E2EE is unavailable (typically no device lock screen is set). */
    LOCAL_ONLY_NO_DEVICE_LOCK,

    /** Google Play Services Block Store is unavailable or returned an error on this device. */
    UNAVAILABLE,
}
