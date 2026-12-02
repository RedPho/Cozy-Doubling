package com.grepho.cozydoubling.e2e.single

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.grepho.cozydoubling.core.MainActivity
import com.grepho.cozydoubling.e2e.BackendTestHelper
import com.grepho.cozydoubling.e2e.E2eTestHarness
import com.grepho.cozydoubling.e2e.openSettingsFromTopBar
import com.grepho.cozydoubling.e2e.registerWithEmailUi
import com.grepho.cozydoubling.e2e.waitUntilNodeExists
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Single-device E2E for E2E-12: café hours on Home ([CAFE-01], [CAFE-02]) and
 * Settings > Notifications ([NOTIF-01], [SOC-07]).
 *
 * scripts/run_e2e.py starts the backend with café hour about 3 hours ahead, so Home is always in
 * the calm "Next café hour …" state and "Save me a seat" is available.
 */
@RunWith(AndroidJUnit4::class)
class CafeHoursE2eTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        scenario = E2eTestHarness.launchMainActivity()
    }

    @After
    fun tearDown() {
        scenario?.close()
        E2eTestHarness.resetAppState()
    }

    @Test
    fun homeCafeCard_saveAndCancelSeat_thenNotificationSwitchesRoundTripToServer() {
        val email = E2eTestHarness.uniqueEmail("cafe")
        val password = "StrongPassword1!"
        composeRule.registerWithEmailUi(email, password)

        // Home: the café card shows the next café hour and the live count line.
        composeRule.waitUntilNodeExists(hasTestTag("cafe_home_card"))
        composeRule.waitUntilNodeExists(hasText("Next café hour", substring = true))
        composeRule.onNodeWithTag("cafe_people_now").assertIsDisplayed()

        // Save me a seat, then cancel it.
        composeRule.onNodeWithTag("cafe_seat_button").performClick()
        composeRule.waitUntilNodeExists(hasText("Seat saved"))
        composeRule.waitUntilNodeExists(hasText("1 seat saved", substring = true))
        composeRule.onNodeWithTag("cafe_seat_button").performClick()
        composeRule.waitUntilNodeExists(hasText("Save me a seat"))

        // Notifications are allowed by the harness, so neither banner shows.
        composeRule.onNodeWithTag("cafe_notification_nudge").assertDoesNotExist()

        // Settings > Notifications.
        composeRule.openSettingsFromTopBar()
        composeRule.onNodeWithTag("settings_notifications_off_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_phone_notifications").performScrollTo().assertIsDisplayed()

        val token = BackendTestHelper.loginTokenViaApi(email, password)
        fun serverSays(cafe: Boolean, friend: Boolean) = composeRule.waitUntil(20_000L) {
            BackendTestHelper.notificationPreferencesViaApi(token) ==
                mapOf("cafe_reminders" to cafe, "friend_activity" to friend)
        }
        serverSays(cafe = true, friend = true)

        composeRule.onNodeWithTag("settings_friend_activity").performScrollTo().performClick()
        serverSays(cafe = true, friend = false)

        composeRule.onNodeWithTag("settings_cafe_reminders").performScrollTo().performClick()
        serverSays(cafe = false, friend = false)

        composeRule.onNodeWithTag("settings_friend_activity").performClick()
        composeRule.onNodeWithTag("settings_cafe_reminders").performClick()
        serverSays(cafe = true, friend = true)
    }
}
