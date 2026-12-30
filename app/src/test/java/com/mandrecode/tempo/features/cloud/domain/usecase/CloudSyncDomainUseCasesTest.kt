package com.mandrecode.tempo.features.cloud.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class CloudSyncDomainUseCasesTest {
    @Test
    fun `isCloudServerConfigured checks non-blank base url`() {
        assertThat(IsCloudServerConfiguredUseCase("")()).isFalse()
        assertThat(IsCloudServerConfiguredUseCase("   ")()).isFalse()
        assertThat(IsCloudServerConfiguredUseCase("https://api.example.com")()).isTrue()
    }

    @Test
    fun `signOut revokes current device and clears local account when online`() =
        runTest {
            val accountFlow = MutableStateFlow<CloudAccount?>(CloudAccount("acc-1", "dev-1"))
            val repo =
                mockk<CloudAccountRepository>(relaxed = true) {
                    every { currentAccount } returns accountFlow
                    coEvery { revokeDevice("dev-1") } returns CloudResult.Success(Unit)
                }

            SignOutCloudAccountUseCase(repo)()

            coVerify(exactly = 1) { repo.revokeDevice("dev-1") }
            coVerify(exactly = 1) { repo.clearCloudAccount() }
        }

    @Test
    fun `signOut still clears local account when revoke fails`() =
        runTest {
            val accountFlow = MutableStateFlow<CloudAccount?>(CloudAccount("acc-1", "dev-1"))
            val repo =
                mockk<CloudAccountRepository>(relaxed = true) {
                    every { currentAccount } returns accountFlow
                    coEvery { revokeDevice("dev-1") } returns CloudResult.Failure(CloudError.NetworkError)
                }

            SignOutCloudAccountUseCase(repo)()

            coVerify(exactly = 1) { repo.revokeDevice("dev-1") }
            coVerify(exactly = 1) { repo.clearCloudAccount() }
        }

    @Test
    fun `signOut still clears local account when revoke throws non-cancellation exception`() =
        runTest {
            val accountFlow = MutableStateFlow<CloudAccount?>(CloudAccount("acc-1", "dev-1"))
            val repo =
                mockk<CloudAccountRepository>(relaxed = true) {
                    every { currentAccount } returns accountFlow
                    coEvery { revokeDevice("dev-1") } throws IllegalStateException("boom")
                }

            SignOutCloudAccountUseCase(repo)()

            coVerify(exactly = 1) { repo.clearCloudAccount() }
        }

    @Test
    fun `signOut times out slow revoke and clears local account`() =
        runTest {
            val accountFlow = MutableStateFlow<CloudAccount?>(CloudAccount("acc-1", "dev-1"))
            val repo =
                mockk<CloudAccountRepository>(relaxed = true) {
                    every { currentAccount } returns accountFlow
                    coEvery { revokeDevice("dev-1") } coAnswers {
                        delay(SignOutCloudAccountUseCase.REVOKE_TIMEOUT_MS + 5_000L)
                        CloudResult.Success(Unit)
                    }
                }

            SignOutCloudAccountUseCase(repo)()

            coVerify(exactly = 1) { repo.clearCloudAccount() }
        }

    @Test
    fun `signOut skips revoke when already signed out`() =
        runTest {
            val accountFlow = MutableStateFlow<CloudAccount?>(null)
            val repo =
                mockk<CloudAccountRepository>(relaxed = true) {
                    every { currentAccount } returns accountFlow
                }

            SignOutCloudAccountUseCase(repo)()

            coVerify(exactly = 0) { repo.revokeDevice(any()) }
            coVerify(exactly = 1) { repo.clearCloudAccount() }
        }

    @Test
    fun `signOut skips redundant clear when revokeDevice already cleared account`() =
        runTest {
            val accountFlow = MutableStateFlow<CloudAccount?>(CloudAccount("acc-1", "dev-1"))
            val repo =
                mockk<CloudAccountRepository>(relaxed = true) {
                    every { currentAccount } returns accountFlow
                    coEvery { revokeDevice("dev-1") } coAnswers {
                        accountFlow.value = null
                        CloudResult.Success(Unit)
                    }
                }

            SignOutCloudAccountUseCase(repo)()

            coVerify(exactly = 1) { repo.revokeDevice("dev-1") }
            coVerify(exactly = 0) { repo.clearCloudAccount() }
        }

    @Test
    fun `signOut propagates outer CancellationException and still clears local account`() =
        runTest {
            val accountFlow = MutableStateFlow<CloudAccount?>(CloudAccount("acc-1", "dev-1"))
            val repo =
                mockk<CloudAccountRepository>(relaxed = true) {
                    every { currentAccount } returns accountFlow
                    coEvery { revokeDevice("dev-1") } throws CancellationException("cancelled")
                }

            val thrown = runCatching { SignOutCloudAccountUseCase(repo)() }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(CancellationException::class.java)
            coVerify(exactly = 1) { repo.clearCloudAccount() }
        }
}
