package com.mandrecode.tempo.core.di

import com.mandrecode.tempo.BuildConfig
import com.mandrecode.tempo.features.cloud.data.repository.CloudAccountAuthenticatedExecutor
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountMetadataStore
import com.mandrecode.tempo.features.cloud.domain.repository.CloudActivityLogStore
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAuthenticatedExecutor
import com.mandrecode.tempo.features.cloud.domain.repository.CloudCredentialStore
import com.mandrecode.tempo.features.cloud.domain.repository.CloudSecretTransferStore
import com.mandrecode.tempo.infrastructure.cloud.BlockStoreCloudSecretTransferStore
import com.mandrecode.tempo.infrastructure.cloud.BlockStoreGateway
import com.mandrecode.tempo.infrastructure.cloud.CloudNetworkActivityInterceptor
import com.mandrecode.tempo.infrastructure.cloud.KeystoreCloudCredentialStore
import com.mandrecode.tempo.infrastructure.cloud.PlayServicesBlockStoreGateway
import com.mandrecode.tempo.infrastructure.cloud.SharedPrefsCloudAccountMetadataStore
import com.mandrecode.tempo.infrastructure.cloud.SharedPrefsCloudActivityLogStore
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import javax.inject.Qualifier
import javax.inject.Singleton

/** Qualifier for the configured Tempo backend API base URL (`BuildConfig.TEMPO_API_BASE_URL`). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class CloudApiBaseUrl

/** Hilt bindings and HTTP client setup for anonymous cloud accounts (#290). */
@Module
@InstallIn(SingletonComponent::class)
abstract class CloudAccountModule {
    @Binds
    @Singleton
    abstract fun bindCloudAuthenticatedExecutor(impl: CloudAccountAuthenticatedExecutor): CloudAuthenticatedExecutor

    @Binds
    @Singleton
    abstract fun bindCloudCredentialStore(impl: KeystoreCloudCredentialStore): CloudCredentialStore

    @Binds
    @Singleton
    abstract fun bindCloudAccountMetadataStore(impl: SharedPrefsCloudAccountMetadataStore): CloudAccountMetadataStore

    @Binds
    @Singleton
    abstract fun bindCloudActivityLogStore(impl: SharedPrefsCloudActivityLogStore): CloudActivityLogStore

    @Binds
    @Singleton
    abstract fun bindBlockStoreGateway(impl: PlayServicesBlockStoreGateway): BlockStoreGateway

    @Binds
    @Singleton
    abstract fun bindCloudSecretTransferStore(impl: BlockStoreCloudSecretTransferStore): CloudSecretTransferStore

    companion object {
        private const val REQUEST_TIMEOUT_MS = 15_000L

        @Provides
        @Singleton
        @CloudApiBaseUrl
        fun provideCloudApiBaseUrl(): String = BuildConfig.TEMPO_API_BASE_URL

        @Provides
        @Singleton
        fun provideCloudHttpClient(activityInterceptor: CloudNetworkActivityInterceptor): HttpClient =
            HttpClient(OkHttp) {
                expectSuccess = false
                followRedirects = false
                engine {
                    addInterceptor(activityInterceptor)
                    config {
                        retryOnConnectionFailure(false)
                    }
                }
                install(ContentNegotiation) {
                    json(
                        Json {
                            ignoreUnknownKeys = true
                            explicitNulls = false
                        },
                    )
                }
                install(HttpTimeout) {
                    connectTimeoutMillis = REQUEST_TIMEOUT_MS
                    requestTimeoutMillis = REQUEST_TIMEOUT_MS
                    socketTimeoutMillis = REQUEST_TIMEOUT_MS
                }
            }
    }
}
