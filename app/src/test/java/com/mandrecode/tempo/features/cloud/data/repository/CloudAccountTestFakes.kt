package com.mandrecode.tempo.features.cloud.data.repository

import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.backup.domain.repository.BackupRepository
import com.mandrecode.tempo.features.backup.domain.usecase.HasLocalDataUseCase
import com.mandrecode.tempo.features.cloud.data.remote.CloudAccountApiClient
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.cloud.domain.repository.CloudCredentialStore
import com.mandrecode.tempo.features.cloud.domain.repository.CloudSecretTransferStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.serialization.json.Json

internal class FakeCredentialStore(
    var stored: CloudCredential? = null,
    var storedLabel: String? = null,
) : CloudCredentialStore {
    var clearCalls = 0
    var saveCalls = 0
    var failSaveWith: Exception? = null

    override fun read(): CloudCredential? = stored

    override fun save(credential: CloudCredential) {
        failSaveWith?.let { throw it }
        saveCalls++
        if (stored?.accountId != credential.accountId) {
            storedLabel = null
        }
        stored = credential
    }

    override fun save(
        credential: CloudCredential,
        displayLabel: String?,
    ) {
        failSaveWith?.let { throw it }
        saveCalls++
        stored = credential
        storedLabel = displayLabel?.trim()?.takeIf { it.isNotEmpty() }
    }

    override fun readDisplayLabel(): String? = storedLabel

    override fun saveDisplayLabel(displayLabel: String?) {
        storedLabel = displayLabel?.trim()?.takeIf { it.isNotEmpty() }
    }

    override fun clear() {
        clearCalls++
        stored = null
        storedLabel = null
    }
}

internal class InMemorySharedPreferences : SharedPreferences {
    val values = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = values.toMutableMap()

    override fun getString(
        key: String?,
        defValue: String?,
    ): String? = values[key] as? String ?: defValue

    override fun getStringSet(
        key: String?,
        defValues: MutableSet<String>?,
    ): MutableSet<String>? = null

    override fun getInt(
        key: String?,
        defValue: Int,
    ): Int = values[key] as? Int ?: defValue

    override fun getLong(
        key: String?,
        defValue: Long,
    ): Long = values[key] as? Long ?: defValue

    override fun getFloat(
        key: String?,
        defValue: Float,
    ): Float = values[key] as? Float ?: defValue

    override fun getBoolean(
        key: String?,
        defValue: Boolean,
    ): Boolean = values[key] as? Boolean ?: defValue

    override fun contains(key: String?): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = InMemoryEditor(values)

    override fun registerOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener?) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener?) = Unit
}

private class InMemoryEditor(
    private val target: MutableMap<String, Any?>,
) : SharedPreferences.Editor {
    private val pending = mutableMapOf<String, Any?>()
    private val removals = mutableSetOf<String>()
    private var clearAll = false

    override fun putString(
        key: String?,
        value: String?,
    ): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }

    override fun putStringSet(
        key: String?,
        values: MutableSet<String>?,
    ): SharedPreferences.Editor = this

    override fun putInt(
        key: String?,
        value: Int,
    ): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }

    override fun putLong(
        key: String?,
        value: Long,
    ): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }

    override fun putFloat(
        key: String?,
        value: Float,
    ): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }

    override fun putBoolean(
        key: String?,
        value: Boolean,
    ): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }

    override fun remove(key: String?): SharedPreferences.Editor = apply { if (key != null) removals += key }

    override fun clear(): SharedPreferences.Editor = apply { clearAll = true }

    override fun commit(): Boolean {
        apply()
        return true
    }

    override fun apply() {
        if (clearAll) target.clear()
        removals.forEach { target.remove(it) }
        target.putAll(pending)
    }
}

internal fun testBackupRepo(hasData: Boolean): BackupRepository =
    mockk {
        coEvery { hasUserData() } returns hasData
    }

internal fun testCloudApiClient(engine: MockEngine): CloudAccountApiClient =
    CloudAccountApiClient(
        httpClient =
            HttpClient(engine) {
                expectSuccess = false
                install(ContentNegotiation) {
                    json(
                        Json {
                            ignoreUnknownKeys = true
                            explicitNulls = false
                        },
                    )
                }
            },
        baseUrl = "https://api.tempo.test",
    )

internal class FakeCloudSecretTransferStore(
    var status: TransferProtectionStatus = TransferProtectionStatus.E2EE_CLOUD_AVAILABLE,
    var storedCredential: CloudCredential? = null,
    var deleteCredentialResult: Boolean = true,
) : CloudSecretTransferStore {
    var checkCalls = 0
    var readCredentialCalls = 0
    var saveCredentialCalls = 0
    var deleteCredentialCalls = 0
    var failDeleteCredentialWith: Exception? = null
    var onReadCredential: (suspend () -> Unit)? = null
    var onSaveCredential: (suspend (CloudCredential) -> Unit)? = null

    override suspend fun checkProtectionStatus(): TransferProtectionStatus {
        checkCalls++
        return status
    }

    override suspend fun saveCloudCredential(credential: CloudCredential): TransferProtectionStatus {
        saveCredentialCalls++
        onSaveCredential?.invoke(credential)
        if (status == TransferProtectionStatus.E2EE_CLOUD_AVAILABLE) {
            storedCredential = credential
        }
        return status
    }

    override suspend fun readCloudCredential(): CloudCredential? {
        readCredentialCalls++
        onReadCredential?.invoke()
        return if (status == TransferProtectionStatus.UNAVAILABLE) null else storedCredential
    }

    override suspend fun deleteCloudCredential(): Boolean {
        deleteCredentialCalls++
        failDeleteCredentialWith?.let { throw it }
        if (deleteCredentialResult) {
            storedCredential = null
        }
        return deleteCredentialResult
    }
}

internal fun testCloudAccountRepository(
    engine: MockEngine,
    store: FakeCredentialStore = FakeCredentialStore(),
    transferStore: FakeCloudSecretTransferStore = FakeCloudSecretTransferStore(),
    backupRepository: BackupRepository = testBackupRepo(hasData = false),
    flags: FeatureFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to true),
    prefs: SharedPreferences = InMemorySharedPreferences(),
): CloudAccountRepositoryImpl =
    CloudAccountRepositoryImpl(
        apiClient = testCloudApiClient(engine),
        credentialStore = store,
        secretTransferStore = transferStore,
        hasLocalData = HasLocalDataUseCase(backupRepository),
        featureFlags = flags,
        pendingDeletePrefsProvider = { prefs },
    )
