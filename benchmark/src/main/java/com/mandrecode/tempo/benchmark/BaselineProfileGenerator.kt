package com.mandrecode.tempo.benchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates Baseline and Startup Profiles for Tempo's critical user journeys.
 *
 * Run locally with an attached device or AVD:
 * `./gradlew :app:generateReleaseBaselineProfile`
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generateStartupProfile() {
        rule.collect(
            packageName = TARGET_PACKAGE,
            includeInStartupProfile = true,
            maxIterations = 5,
            profileBlock = {
                pressHome()
                startActivityAndWait()
                device.waitForIdle()
            },
        )
    }

    @Test
    fun generateBaselineProfile() {
        rule.collect(
            packageName = TARGET_PACKAGE,
            includeInStartupProfile = false,
            maxIterations = 5,
            profileBlock = {
                pressHome()
                startActivityAndWait()
                dismissOnboardingIfPresent(device)
                visitMainTabsAndScroll(device)
                openAndDismissQuickAddIfPresent(device)
            },
        )
    }

    private fun dismissOnboardingIfPresent(device: UiDevice) {
        val skip = device.wait(Until.findObject(By.text(ONBOARDING_SKIP_LABEL)), SHORT_WAIT_MS)
        if (skip != null) {
            skip.click()
            device.waitForIdle()
        }
    }

    private fun visitMainTabsAndScroll(device: UiDevice) {
        for (label in MAIN_TAB_LABELS) {
            val tab =
                device.findObject(By.desc(label))
                    ?: device.findObject(By.text(label))
            if (tab != null) {
                tab.click()
                device.waitForIdle()
                scrollActiveContent(device)
            }
        }
    }

    private fun scrollActiveContent(device: UiDevice) {
        val scrollable = device.findObject(By.scrollable(true)) ?: return
        scrollable.setGestureMargin(device.displayWidth / SCROLL_MARGIN_DIVISOR)
        scrollable.fling(Direction.DOWN)
        device.waitForIdle()
        scrollable.fling(Direction.UP)
        device.waitForIdle()
    }

    private fun openAndDismissQuickAddIfPresent(device: UiDevice) {
        val addButton =
            device.findObject(By.descContains(ADD_LABEL_FRAGMENT))
                ?: device.findObject(By.textContains(ADD_LABEL_FRAGMENT))
                ?: return
        addButton.click()
        device.waitForIdle()
        device.pressBack()
        device.waitForIdle()
    }

    private companion object {
        const val TARGET_PACKAGE = "com.mandrecode.tempo"
        const val ONBOARDING_SKIP_LABEL = "Skip"
        const val ADD_LABEL_FRAGMENT = "Add"
        const val SHORT_WAIT_MS = 2_000L
        const val SCROLL_MARGIN_DIVISOR = 5
        val MAIN_TAB_LABELS = listOf("Tasks", "Routines", "Focus")
    }
}
