package com.grepho.cozydoubling.e2e.single

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasParent
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.grepho.cozydoubling.core.MainActivity
import com.grepho.cozydoubling.e2e.BackendTestHelper
import com.grepho.cozydoubling.e2e.E2eTestHarness
import com.grepho.cozydoubling.e2e.openSettingsFromTopBar
import com.grepho.cozydoubling.e2e.registerWithEmailUi
import com.grepho.cozydoubling.e2e.waitUntilNodeDoesNotExist
import com.grepho.cozydoubling.e2e.waitUntilNodeExists
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Single-device E2E for E2E-12: the shared focus hour on Home ([CAFE-08]: compact card and details
 * sheet; [CAFE-01], [CAFE-02], [CAFE-06], [CAFE-07]) and Settings > Notifications ([NOTIF-01], [SOC-07]).
 *
 * scripts/run_e2e.py starts the backend with the hour about 3 hours ahead, so Home is always in the
 * calm Later state ("Shared focus hour · … at …") and "I'll be there" is available.
 *
 * The card is one clickable surface, so its chips and lines are found in the unmerged tree.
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
    fun homeCafeCard_detailsSheet_saveAndCancelSeat_thenNotificationSwitchesRoundTripToServer() {
        val email = E2eTestHarness.uniqueEmail("cafe")
        val password = "StrongPassword1!"
        composeRule.registerWithEmailUi(email, password)

        // Home: the compact card with the next hour, 3× Leaves, an empty stamp card and "I'll be there".
        composeRule.waitUntilNodeExists(hasTestTag("cafe_home_card"))
        composeRule.waitUntilNodeExists(hasText("Shared focus hour · ", substring = true), useUnmergedTree = true)
        composeRule.onNodeWithTag("cafe_leaves_chip", useUnmergedTree = true).assertIsDisplayed()
        // The chip's tag is on its surface; its words are the text inside it.
        composeRule.onNode(hasParent(hasTestTag("cafe_stamp_chip")) and hasText("☕ 0/10"), useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNode(hasTestTag("cafe_seat_button") and hasText("I'll be there")).assertIsDisplayed()
        // A new person sees one line about the reward, which opens the sheet.
        composeRule.onNode(hasText("Fill the card to unlock a special theme ›"), useUnmergedTree = true).assertIsDisplayed()

        // Tapping the card opens the details sheet: description, cities, 10 cups and the reward tile.
        composeRule.onNodeWithTag("cafe_title", useUnmergedTree = true).performClick()
        composeRule.waitUntilNodeExists(hasTestTag("cafe_details_sheet"))
        composeRule.waitUntilNodeExists(hasText("Anyone can drop in.", substring = true), useUnmergedTree = true)
        composeRule.onNodeWithTag("cafe_cities", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("cafe_stamp_row", useUnmergedTree = true).performScrollTo()
        composeRule.onNode(hasText("0/10"), useUnmergedTree = true).assertExists()
        composeRule.onNode(hasText("Fill the card to unlock a special theme"), useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("cafe_card_reward_tile", useUnmergedTree = true).assertExists()

        // "I'll be there" in the sheet: the sheet's line counts me in, and the card's button changed too.
        composeRule.onNodeWithTag("cafe_sheet_seat_button").performScrollTo().performClick()
        composeRule.waitUntilNodeExists(hasTestTag("cafe_sheet_seat_button") and hasText("✓ You'll be there"))
        composeRule.waitUntilNodeExists(
            hasTestTag("cafe_seat_line") and (hasText("You and ", substring = true) or
                hasText("Leaves between", substring = true)),
            useUnmergedTree = true
        )
        Espresso.pressBack()
        composeRule.waitUntilNodeDoesNotExist(hasTestTag("cafe_details_sheet"))
        composeRule.onNode(hasTestTag("cafe_seat_button") and hasText("✓ You'll be there")).assertIsDisplayed()

        // Tapping it again on the card gives the place up.
        composeRule.onNodeWithTag("cafe_seat_button").performClick()
        composeRule.waitUntilNodeExists(hasTestTag("cafe_seat_button") and hasText("I'll be there"))

        // Notifications are allowed by the harness, so no nudge shows on the card or in the sheet.
        composeRule.onNodeWithTag("cafe_card_nudge", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("cafe_notification_nudge", useUnmergedTree = true).assertDoesNotExist()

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
