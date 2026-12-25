package com.termiusx

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityLaunchTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun mainActivityLaunchesAndCompletesOnboardingToMainTabs() {
        composeRule.waitUntilAtLeastOneExists(hasTestTag("btn_onboarding_next"), timeoutMillis = 5_000)
        // Step 0 -> 1 -> 2 -> 3 -> Finish
        repeat(3) {
            composeRule.onNodeWithTag("btn_onboarding_next").performClick()
            composeRule.waitForIdle()
        }
        composeRule.waitUntilAtLeastOneExists(hasTestTag("btn_onboarding_finish"), timeoutMillis = 5_000)
        composeRule.onNodeWithTag("btn_onboarding_finish").performClick()
        composeRule.waitUntilAtLeastOneExists(hasTestTag("nav_connections"), timeoutMillis = 5_000)
        composeRule.onNodeWithTag("nav_connections").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_hosts").performClick()
        composeRule.waitForIdle()
    }
}
