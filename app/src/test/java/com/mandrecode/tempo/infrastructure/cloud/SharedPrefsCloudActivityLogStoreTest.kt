package com.mandrecode.tempo.infrastructure.cloud

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.cloud.data.repository.InMemorySharedPreferences
import com.mandrecode.tempo.features.cloud.domain.model.CloudActivityDirection
import com.mandrecode.tempo.features.cloud.domain.model.CloudLogLevel
import com.mandrecode.tempo.features.cloud.domain.model.CloudNetworkActivityEntry
import com.mandrecode.tempo.features.cloud.domain.model.CloudOperationType
import com.mandrecode.tempo.features.cloud.domain.model.CloudRequestOutcome
import org.junit.Before
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant

class SharedPrefsCloudActivityLogStoreTest {
    private lateinit var prefs: InMemorySharedPreferences
    private lateinit var store: SharedPrefsCloudActivityLogStore
    private val t1 = Instant.parse("2026-12-30T10:00:00Z")
    private val fixedClock =
        object : Clock {
            override fun now(): Instant = t1
        }

    @Before
    fun setup() {
        prefs = InMemorySharedPreferences()
        store =
            SharedPrefsCloudActivityLogStore(
                prefsProvider = { prefs },
                clock = fixedClock,
                maxNetworkEntries = 2,
                maxAppLogEntries = 2,
            )
    }

    private fun entry(
        id: String,
        path: String = "/v1/sync/pull",
    ) = CloudNetworkActivityEntry(
        id = id,
        timestamp = t1,
        operation = CloudOperationType.SYNC_PULL,
        direction = CloudActivityDirection.INBOUND,
        method = "GET",
        sanitizedPath = path,
        statusCode = 200,
        outcome = CloudRequestOutcome.SUCCESS,
        durationMs = 10,
        requestBytes = null,
        responseBytes = 64,
        correlationId = "cid-$id",
        errorSummary = null,
    )

    @Test
    fun givenOverCapacityEntries_whenRecorded_thenEvictsOldestAndKeepsNewestFirst() {
        store.recordNetworkActivity(entry("1"))
        store.recordNetworkActivity(entry("2"))
        store.recordNetworkActivity(entry("3"))

        assertThat(
            store.activity.value.networkEntries
                .map { it.id },
        ).containsExactly("3", "2")
            .inOrder()

        store.recordAppLog(CloudLogLevel.INFO, "SyncEngine", "m1")
        store.recordAppLog(CloudLogLevel.WARN, "SyncEngine", "m2")
        store.recordAppLog(CloudLogLevel.ERROR, "SyncEngine", "m3")

        assertThat(
            store.activity.value.appLogs
                .map { it.message },
        ).containsExactly("m3", "m2")
            .inOrder()
    }

    @Test
    fun givenUnsanitizedInput_whenRecorded_thenSanitizesBeforePersisting() {
        store.recordNetworkActivity(entry("1", path = "/v1/sync/pull?cursor=secretCursor"))
        store.recordAppLog(CloudLogLevel.WARN, "Auth", "Bearer secretTok email@example.com")

        val rawStored = prefs.values[SharedPrefsCloudActivityLogStore.KEY_ACTIVITY_JSON] as String
        assertThat(rawStored).doesNotContain("secretCursor")
        assertThat(rawStored).doesNotContain("secretTok")
        assertThat(rawStored).doesNotContain("email@example.com")
    }

    @Test
    fun givenCorruptJson_whenInitialized_thenFailsClosedAndClears() {
        prefs.values[SharedPrefsCloudActivityLogStore.KEY_ACTIVITY_JSON] = "{bad-json"
        val reloaded = SharedPrefsCloudActivityLogStore(prefsProvider = { prefs }, clock = fixedClock)

        assertThat(reloaded.activity.value.isEmpty).isTrue()
        assertThat(prefs.values).isEmpty()
    }

    @Test
    fun givenPersistedEntries_whenCleared_thenRemovesEverything() {
        store.recordNetworkActivity(entry("1"))
        store.recordAppLog(CloudLogLevel.INFO, "App", "started")

        store.clear()

        assertThat(store.activity.value.isEmpty).isTrue()
        assertThat(prefs.values).isEmpty()
    }
}
