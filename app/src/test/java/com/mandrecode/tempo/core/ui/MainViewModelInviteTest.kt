package com.mandrecode.tempo.core.ui

import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.preferences.OnboardingPreferencesRepository
import com.mandrecode.tempo.core.data.preferences.ThemePreferencesRepository
import com.mandrecode.tempo.core.domain.model.ThemeMode
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test

class MainViewModelInviteTest {
    @Test
    fun givenInviteToken_whenSetAndConsumed_thenKeptStrictlyInMemory() {
        val savedStateHandle = SavedStateHandle()
        val themePrefs =
            mockk<ThemePreferencesRepository> {
                every { getThemeMode() } returns flowOf(ThemeMode.SYSTEM)
                every { getUseTempoColors() } returns flowOf(true)
            }
        val onboardingPrefs =
            mockk<OnboardingPreferencesRepository> {
                every { isCompleted } returns MutableStateFlow(true)
            }
        val viewModel = MainViewModel(savedStateHandle, themePrefs, onboardingPrefs)
        val token = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-abcde"

        assertThat(viewModel.pendingInviteToken.value).isNull()

        viewModel.setPendingInviteToken(token)
        assertThat(viewModel.pendingInviteToken.value).isEqualTo(token)
        assertThat(savedStateHandle.keys()).isEmpty()

        viewModel.consumePendingInviteToken()
        assertThat(viewModel.pendingInviteToken.value).isNull()
        assertThat(savedStateHandle.keys()).isEmpty()
    }
}
