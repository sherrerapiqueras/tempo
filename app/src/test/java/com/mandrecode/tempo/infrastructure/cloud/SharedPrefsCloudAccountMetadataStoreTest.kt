package com.mandrecode.tempo.infrastructure.cloud

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.cloud.data.repository.InMemorySharedPreferences
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import org.junit.Before
import org.junit.Test
import kotlin.time.Instant

class SharedPrefsCloudAccountMetadataStoreTest {
    private lateinit var prefs: InMemorySharedPreferences
    private lateinit var store: SharedPrefsCloudAccountMetadataStore
    private val t1 = Instant.parse("2026-12-30T10:00:00Z")
    private val t2 = Instant.parse("2026-12-30T11:00:00Z")
    private val dev1 = CloudDevice(id = "dev-1", createdAt = t1, lastSeenAt = t2, isCurrent = true)
    private val dev2 = CloudDevice(id = "dev-2", createdAt = t1, lastSeenAt = t1, isCurrent = false)

    @Before
    fun setup() {
        prefs = InMemorySharedPreferences()
        store = SharedPrefsCloudAccountMetadataStore(prefsProvider = { prefs })
    }

    @Test
    fun givenDevicesAndProviders_whenSaved_thenRoundTripsWithoutClobbering() {
        store.saveDevices("acc-1", listOf(dev1, dev2), t1)
        store.saveLinkedProviders("acc-1", listOf(IdentityProvider.GOOGLE), t2)

        val cached = store.read("acc-1")
        assertThat(cached).isNotNull()
        assertThat(cached?.accountId).isEqualTo("acc-1")
        assertThat(cached?.devices).containsExactly(dev1, dev2).inOrder()
        assertThat(cached?.linkedProviders).containsExactly(IdentityProvider.GOOGLE)
        assertThat(cached?.devicesUpdatedAt).isEqualTo(t1)
        assertThat(cached?.summaryUpdatedAt).isEqualTo(t2)
    }

    @Test
    fun givenCachedMetadata_whenReadForDifferentAccount_thenClearsAndReturnsNull() {
        store.saveDevices("acc-1", listOf(dev1), t1)

        assertThat(store.read("acc-2")).isNull()
        assertThat(store.read("acc-1")).isNull()
        assertThat(prefs.values).isEmpty()
    }

    @Test
    fun givenCorruptJson_whenRead_thenClearsAndReturnsNull() {
        prefs.values[SharedPrefsCloudAccountMetadataStore.KEY_METADATA_JSON] = "{not-valid-json"

        assertThat(store.read("acc-1")).isNull()
        assertThat(prefs.values).isEmpty()
    }

    @Test
    fun givenCachedMetadata_whenCleared_thenRemovesEntry() {
        store.saveLinkedProviders("acc-1", listOf(IdentityProvider.GOOGLE), t1)
        store.clear()

        assertThat(store.read("acc-1")).isNull()
        assertThat(prefs.values).isEmpty()
    }

    @Test
    fun givenMetadataToString_whenFormatted_thenRedactsAccountId() {
        store.saveDevices("secret-account-id", listOf(dev1), t1)
        val cached = store.read("secret-account-id")

        assertThat(cached.toString()).doesNotContain("secret-account-id")
        assertThat(cached.toString()).contains("accountId=[REDACTED]")
    }
}
