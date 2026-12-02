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
 * Single-device E2E for E2E-12: The Long Table (café hours) on Home ([CAFE-01], [CAFE-02], [CAFE-05],
 * [CAFE-06], [CAFE-07]) and Settings > Notifications ([NOTIF-01], [SOC-07]).
 *
 * scripts/run_e2e.py starts the backend with the table about 3 hours ahead, so Home is always in
 * the calm "The Long Table · today at …" state and "Pull up a chair" is available.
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

        // Home: the card shows the next Long Table, who is coming, 3× Leaves and an empty stamp card.
        composeRule.waitUntilNodeExists(hasTestTag("cafe_home_card"))
        composeRule.waitUntilNodeExists(hasText("The Long Table · ", substring = true))
        composeRule.onNodeWithTag("cafe_people_now").assertIsDisplayed()
        composeRule.onNodeWithTag("cafe_seat_line").assertIsDisplayed()
        composeRule.onNodeWithTag("cafe_leaves_chip").assertIsDisplayed()
        composeRule.waitUntilNodeExists(hasText("0/10 stamps", substring = true))
        // A new person sees what the full card unlocks, in the theme's own colours, before earning it.
        composeRule.waitUntilNodeExists(hasText("Fill the card to unlock The Long Table theme"))
        composeRule.onNodeWithTag("cafe_card_reward_tile", useUnmergedTree = true).assertIsDisplayed()

        // Pull up a chair: the line now counts me in; then give it up again.
        composeRule.onNodeWithTag("cafe_seat_button").performClick()
        composeRule.waitUntilNodeExists(hasText("Your chair is saved"))
        composeRule.waitUntilNodeExists(
            hasTestTag("cafe_seat_line") and (hasText("You're first at the table", substring = true) or
                hasText("You and ", substring = true))
        )
        composeRule.onNodeWithTag("cafe_seat_button").performClick()
        composeRule.waitUntilNodeExists(hasText("Pull up a chair"))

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
