package com.mandrecode.tempo.features.cloud.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class CloudAccountUseCasesTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val sampleAccount = CloudAccount(accountId = "acc-1", deviceId = "dev-1")
    private val sampleDevice =
        CloudDevice(
            id = "dev-1",
            createdAt = Instant.parse("2026-12-20T10:00:00Z"),
            lastSeenAt = Instant.parse("2026-12-22T20:00:00Z"),
            isCurrent = true,
        )

    @Test
    fun givenRepository_whenUseCasesInvoked_thenDelegateCorrectly() =
        runTest {
            val state = MutableStateFlow<CloudAccount?>(sampleAccount)
            val repository =
                mockk<CloudAccountRepository>(relaxed = true) {
                    every { currentAccount } returns state
                    coEvery { createAnonymousAccount() } returns CloudResult.Success(sampleAccount)
                    coEvery { listDevices() } returns CloudResult.Success(listOf(sampleDevice))
                    coEvery { revokeDevice("dev-2") } returns CloudResult.Success(Unit)
                }

            assertThat(ObserveCloudAccountUseCase(repository)().value).isEqualTo(sampleAccount)
            assertThat(CreateAnonymousAccountUseCase(repository, dispatcher)())
                .isEqualTo(CloudResult.Success(sampleAccount))
            assertThat(ListCloudDevicesUseCase(repository, dispatcher)())
                .isEqualTo(CloudResult.Success(listOf(sampleDevice)))
            assertThat(RevokeCloudDeviceUseCase(repository, dispatcher)(" dev-2 "))
                .isEqualTo(CloudResult.Success(Unit))
            coVerify(exactly = 1) { repository.revokeDevice("dev-2") }
        }

    @Test
    fun givenBlankDeviceId_whenRevokingDevice_thenReturnsInvalidRequestWithoutCallingRepository() =
        runTest {
            val repository = mockk<CloudAccountRepository>(relaxed = true)
            val useCase = RevokeCloudDeviceUseCase(repository, dispatcher)

            val result = useCase("   ")

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.InvalidRequest))
            coVerify(exactly = 0) { repository.revokeDevice(any()) }
        }
}
