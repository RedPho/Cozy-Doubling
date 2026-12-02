package com.grepho.cozydoubling

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.grepho.cozydoubling.features.home.HOME_SCROLL_TAG
import com.grepho.cozydoubling.features.home.HomePage
import com.grepho.cozydoubling.features.journey.JOURNEY_SCROLL_TAG
import com.grepho.cozydoubling.features.journey.JourneyPage
import com.grepho.cozydoubling.features.journey.ProfileUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [UI-02] On a short screen (a tablet or phone in landscape, under the top and bottom bars) every line
 * of a page can still be reached: the page scrolls instead of cutting the text off.
 */
@RunWith(AndroidJUnit4::class)
class SmallScreenLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun journeyFocusTimeIsReachableOnAShortScreen() {
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.size(width = 900.dp, height = 260.dp)) {
                    JourneyPage(uiState = ProfileUiState(username = "İlayda", totalLeaves = 2984, totalFocusMinutes = 125))
                }
            }
        }
        val focusTime = context.getString(R.string.journey_focus_time)
        composeRule.onNodeWithTag(JOURNEY_SCROLL_TAG).performScrollToNode(hasText(focusTime))
        composeRule.onNodeWithText(focusTime).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.summary_time_format_hours, 2, 5)).assertIsDisplayed()
    }

    @Test
    fun homePromptIsReachableUnderATallCafeCard() {
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.size(width = 700.dp, height = 300.dp)) {
                    HomePage(
                        topBar = {},
                        onFocusClick = {},
                        cafeCard = {
                            // Stands in for a Long Table card with its stamp row, as tall as the screen.
                            Text("Long Table card")
                            Spacer(Modifier.height(280.dp))
                        }
                    )
                }
            }
        }
        val prompt = context.getString(R.string.home_ready_prompt)
        composeRule.onNodeWithTag(HOME_SCROLL_TAG).performScrollToNode(hasText(prompt))
        composeRule.onNodeWithText(prompt).assertIsDisplayed()
    }
}
