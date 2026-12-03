package com.grepho.cozydoubling.e2e.single

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.grepho.cozydoubling.core.MainActivity
import com.grepho.cozydoubling.core.di.ServiceLocator
import com.grepho.cozydoubling.e2e.BackendTestHelper
import com.grepho.cozydoubling.e2e.E2eTestHarness
import com.grepho.cozydoubling.e2e.openOasisSubTab
import com.grepho.cozydoubling.e2e.openSettingsFromTopBar
import com.grepho.cozydoubling.e2e.signInWithEmailUi
import com.grepho.cozydoubling.e2e.signOutFromHome
import com.grepho.cozydoubling.e2e.waitUntilNodeDoesNotExist
import com.grepho.cozydoubling.e2e.waitUntilNodeExists
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Single-device E2E covering E2E-07 (Themes tab & Supporter Subscriptions),
 * E2E-08 (Theme Customization: see, buy and use themes in one place), E2E-05 (Journey Stats),
 * and E2E-11 (Theme Persistence & Expiration Webhook Auto-Revert).
 */
@RunWith(AndroidJUnit4::class)
class ShopInventoryJourneyE2eTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        E2eTestHarness.requireSimulatedPurchases()
        scenario = E2eTestHarness.launchMainActivity()
    }

    @After
    fun tearDown() {
        scenario?.close()
        E2eTestHarness.resetAppState()
    }

    private fun scrollToTheme(id: String) {
        composeRule.onNodeWithTag("themes_list").performScrollToNode(hasTestTag("theme_card_$id"))
    }

    private fun scrollToSupporterCard() {
        composeRule.onNodeWithTag("themes_list").performScrollToNode(hasTestTag("supporter_card"))
    }

    private fun earn102Leaves(email: String, password: String, why: String) {
        // Task rewards are capped at 20 per session server-side, so split across two sessions (2 x 17 x 3 = 102).
        repeat(2) {
            BackendTestHelper.completeRealSessionViaApi(
                email = email,
                password = password,
                tasksCompleted = 17,
                lastTaskText = why
            )
        }
        runBlocking { ServiceLocator.profileRepository.refreshProfile() }
    }

    @Test
    fun themesTab_needLeaves_buyAndUse_switchBack_supporterPass_andJourneyStats() {
        val email = E2eTestHarness.uniqueEmail("shop_econ")
        val password = "CozyPass123!"

        composeRule.signInWithEmailUi(email, password)

        // 1. One Themes tab: System Default is in use, the Supporter card is at the end.
        composeRule.openOasisSubTab("Themes")
        composeRule.waitUntilNodeExists(hasTestTag("theme_in_use_system_default"))
        composeRule.onNodeWithText("Inventory").assertDoesNotExist()
        scrollToSupporterCard()
        composeRule.waitUntilNodeExists(hasText("Cozy Supporter"))
        composeRule.waitUntilNodeExists(hasText("Monthly"))

        // 2. Not enough Leaves (0 < 100): the price is shown but can't be tapped, and says how many are missing.
        scrollToTheme("theme_peach_blossom")
        composeRule.onNodeWithTag("theme_buy_theme_peach_blossom").assertIsNotEnabled()
        composeRule.waitUntilNodeExists(hasText("100 more Leaves needed"))

        // 3. Earn 102 Leaves via the real backend; the button becomes tappable.
        earn102Leaves(email, password, "Earn leaves for Peach Blossom")
        composeRule.waitUntilNodeExists(hasText("102"))
        scrollToTheme("theme_peach_blossom")
        composeRule.waitUntilNodeExists(hasTestTag("theme_buy_theme_peach_blossom"))

        // Edge case: Cancel does not buy.
        composeRule.onNodeWithTag("theme_buy_theme_peach_blossom").performClick()
        composeRule.waitUntilNodeExists(hasText("Unlock and use?"))
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitUntilNodeDoesNotExist(hasText("Unlock and use?"))
        composeRule.onNodeWithTag("theme_buy_theme_peach_blossom").assertIsDisplayed()

        // Happy path: buying applies the theme at once (100 Leaves -> balance 2).
        composeRule.onNodeWithTag("theme_buy_theme_peach_blossom").performClick()
        composeRule.waitUntilNodeExists(hasText("Unlock and use?"))
        composeRule.onNodeWithTag("theme_unlock_confirm").performClick()
        composeRule.waitUntilNodeExists(hasTestTag("theme_in_use_theme_peach_blossom"))
        composeRule.waitUntilNodeExists(hasText("2"))

        // 4. Still in use after leaving the tab.
        composeRule.onNodeWithText("Home").performClick()
        composeRule.waitUntilNodeExists(hasText("Start Focus"))
        composeRule.openOasisSubTab("Themes")
        composeRule.waitUntilNodeExists(hasTestTag("theme_in_use_theme_peach_blossom"))

        // 5. Switch back to System Default with "Use".
        scrollToTheme("system_default")
        composeRule.onNodeWithTag("theme_use_system_default").performClick()
        composeRule.waitUntilNodeExists(hasTestTag("theme_in_use_system_default"))
        composeRule.waitUntilNodeExists(hasTestTag("theme_use_theme_peach_blossom"))

        // 6. Monthly Supporter Pass unlocks Midnight Velvet, which can be used right here.
        scrollToSupporterCard()
        composeRule.onNodeWithText("Monthly").performClick()
        composeRule.waitUntilNodeExists(hasText("Thank you for being a supporter!", substring = true))
        scrollToTheme("theme_midnight_velvet")
        composeRule.onNodeWithTag("theme_use_theme_midnight_velvet").performClick()
        composeRule.waitUntilNodeExists(hasTestTag("theme_in_use_theme_midnight_velvet"))

        // 7. Journey dashboard reflects the remaining balance (2) and focus stats.
        composeRule.onNodeWithText("Journey").performClick()
        composeRule.waitUntilNodeExists(hasText("Total Leaves"))
        composeRule.waitUntilNodeExists(hasText("Time in Deep Focus"))
        composeRule.waitUntilNodeExists(hasText("2"))

        // 8. Settings shows Manage Subscription and Restore Purchases works.
        composeRule.openSettingsFromTopBar()
        composeRule.waitUntilNodeExists(hasText("Manage Subscription"))
        composeRule.onNodeWithText("Restore Purchases").performScrollTo().performClick()
        composeRule.waitUntilNodeExists(hasText("Manage Subscription"))
        composeRule.onNodeWithContentDescription("OK").performClick()
    }

    @Test
    fun themesEdgeCases_supporterButtonScroll_yearlyPass_signOutPersistence_andExpirationAutoRevert() {
        val email = E2eTestHarness.uniqueEmail("shop_expire")
        val password = "CozyPass123!"

        composeRule.signInWithEmailUi(email, password)
        val userId = E2eTestHarness.currentUserId()

        // Earn 102 Leaves so Peach Blossom stays owned even after the Supporter pass expires.
        earn102Leaves(email, password, "Earn leaves before supporter test")

        composeRule.openOasisSubTab("Themes")
        composeRule.waitUntilNodeExists(hasText("102"))

        // Buy Peach Blossom: it is applied straight away.
        scrollToTheme("theme_peach_blossom")
        composeRule.onNodeWithTag("theme_buy_theme_peach_blossom").performClick()
        composeRule.waitUntilNodeExists(hasText("Unlock and use?"))
        composeRule.onNodeWithTag("theme_unlock_confirm").performClick()
        composeRule.waitUntilNodeExists(hasTestTag("theme_in_use_theme_peach_blossom"))

        // Edge case: "Get Pass" on premium Midnight Velvet scrolls to the Cozy Supporter card.
        scrollToTheme("theme_midnight_velvet")
        composeRule.onNodeWithTag("theme_supporter_theme_midnight_velvet").performClick()
        composeRule.waitUntilNodeExists(hasText("Cozy Supporter"))
        composeRule.waitUntilNodeExists(hasText("Yearly"))

        // Sign out -> sign back in -> Peach Blossom is still in use.
        composeRule.onNodeWithText("Home").performClick()
        composeRule.signOutFromHome()
        composeRule.signInWithEmailUi(email, password)

        composeRule.openOasisSubTab("Themes")
        composeRule.waitUntilNodeExists(hasTestTag("theme_in_use_theme_peach_blossom"))

        // Yearly Supporter Pass, then use Midnight Velvet.
        scrollToSupporterCard()
        composeRule.onNodeWithText("Yearly").performClick()
        composeRule.waitUntilNodeExists(hasText("Thank you for being a supporter!", substring = true))
        scrollToTheme("theme_midnight_velvet")
        composeRule.onNodeWithTag("theme_use_theme_midnight_velvet").performClick()
        composeRule.waitUntilNodeExists(hasTestTag("theme_in_use_theme_midnight_velvet"))

        // Edge case: RevenueCat EXPIRATION webhook expires the pass and reverts a premium theme to System Default.
        BackendTestHelper.triggerSupporterExpirationWebhook(userId)

        // Navigate Home -> Oasis -> Themes (nav changes trigger refreshProfile()).
        composeRule.onNodeWithText("Home").performClick()
        composeRule.waitUntilNodeExists(hasText("Start Focus"))
        composeRule.openOasisSubTab("Themes")

        composeRule.waitUntilNodeExists(hasTestTag("theme_in_use_system_default"))
        scrollToTheme("theme_midnight_velvet")
        composeRule.waitUntilNodeExists(hasTestTag("theme_supporter_theme_midnight_velvet"))

        // The bought basic theme (Peach Blossom) stays usable; Manage Subscription disappears in Settings.
        scrollToTheme("theme_peach_blossom")
        composeRule.waitUntilNodeExists(hasTestTag("theme_use_theme_peach_blossom"))

        composeRule.openSettingsFromTopBar()
        composeRule.onNodeWithText("Manage Subscription").assertDoesNotExist()
    }
}
