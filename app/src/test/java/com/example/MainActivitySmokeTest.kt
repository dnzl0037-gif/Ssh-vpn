package com.example

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MainActivitySmokeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun launchesAndNavigatesTabsAndModeEditors() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_mode_badge").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mode_card_xray").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("v2ray_back_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("nav_profiles").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("add_profile_fab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mode_card_ssh").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ssh_editor_back").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("nav_stats").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_logs").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("open_about_card").performClick()
        composeRule.waitForIdle()
    }
}
