package com.mandrecode.tempo.backend.features.accounts.domain.model

/**
 * Supported external OIDC identity providers for optional account recovery and linking.
 */
enum class IdentityProvider(
    val wireName: String,
) {
    GOOGLE("google"),
    APPLE("apple"),
    ;

    companion object {
        fun parse(raw: String): IdentityProvider? {
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull { it.wireName == normalized }
        }
    }
}
