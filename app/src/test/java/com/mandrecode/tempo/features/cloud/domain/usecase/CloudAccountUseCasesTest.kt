package com.mandrecode.tempo.features.cloud.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.cloud.domain.model.AccountLinkResult
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccountSummary
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.model.GoogleIdTokenCredential
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.model.LinkOutcome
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

    @Test
    fun givenLinkingAndSignInUseCases_whenInvoked_thenTrimAndValidateTokens() =
        runTest {
            val summary =
                CloudAccountSummary(
                    accountId = "acc-1",
                    createdAt = Instant.parse("2026-12-20T10:00:00Z"),
                    linkedProviders = listOf(IdentityProvider.GOOGLE),
                    deviceCount = 1,
                )
            val linkResult =
                AccountLinkResult(
                    outcome = LinkOutcome.LINKED,
                    accountId = "acc-1",
                    linkedProviders = listOf(IdentityProvider.GOOGLE),
                )
            val repository =
                mockk<CloudAccountRepository>(relaxed = true) {
                    coEvery { getAccountSummary() } returns CloudResult.Success(summary)
                    coEvery { linkGoogleAccount("tok", "Sergio", true, "nonce-1") } returns
                        CloudResult.Success(linkResult)
                    coEvery { signInWithGoogle("tok", "Sergio", null) } returns CloudResult.Success(sampleAccount)
                }

            assertThat(GetCloudAccountSummaryUseCase(repository, dispatcher)())
                .isEqualTo(CloudResult.Success(summary))
            assertThat(
                LinkGoogleAccountUseCase(repository, dispatcher)(
                    idToken = " tok ",
                    displayLabel = " Sergio ",
                    confirmMerge = true,
                    nonce = " nonce-1 ",
                ),
            ).isEqualTo(CloudResult.Success(linkResult))
            assertThat(
                SignInWithGoogleUseCase(repository, dispatcher)(
                    idToken = " tok ",
                    displayLabel = " Sergio ",
                    nonce = "   ",
                ),
            ).isEqualTo(CloudResult.Success(sampleAccount))

            assertThat(LinkGoogleAccountUseCase(repository, dispatcher)("   "))
                .isEqualTo(CloudResult.Failure(CloudError.InvalidRequest))
            assertThat(SignInWithGoogleUseCase(repository, dispatcher)(""))
                .isEqualTo(CloudResult.Failure(CloudError.InvalidRequest))

            val credFormatted =
                GoogleIdTokenCredential(
                    idToken = "super-secret-jwt",
                    displayLabel = "Sergio",
                    rawNonce = "super-secret-nonce",
                ).toString()
            assertThat(credFormatted).doesNotContain("super-secret-jwt")
            assertThat(credFormatted).doesNotContain("super-secret-nonce")
            assertThat(credFormatted).doesNotContain("Sergio")
            assertThat(credFormatted).contains("[REDACTED]")
        }

    @Test
    fun givenExportAndDeleteUseCases_whenInvoked_thenDelegateToRepository() =
        runTest {
            val rawJson = """{"exportVersion":1}"""
            val repository =
                mockk<CloudAccountRepository>(relaxed = true) {
                    coEvery { exportAccountData() } returns CloudResult.Success(rawJson)
                    coEvery { deleteAccount() } returns CloudResult.Success(Unit)
                }

            assertThat(ExportCloudDataUseCase(repository, dispatcher)())
                .isEqualTo(CloudResult.Success(rawJson))
            assertThat(DeleteCloudAccountUseCase(repository, dispatcher)())
                .isEqualTo(CloudResult.Success(Unit))
            coVerify(exactly = 1) { repository.exportAccountData() }
            coVerify(exactly = 1) { repository.deleteAccount() }
        }
}
