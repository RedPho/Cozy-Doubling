package com.grepho.cozydoubling

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.grepho.cozydoubling.core.cafe.CafeFace
import com.grepho.cozydoubling.core.cafe.CafeHourWindow
import com.grepho.cozydoubling.core.cafe.CafePhase
import com.grepho.cozydoubling.core.cafe.NextCardReward
import com.grepho.cozydoubling.core.components.CozyTopBar
import com.grepho.cozydoubling.features.cafe.CafeHomeCardContent
import com.grepho.cozydoubling.features.cafe.CafeUiState
import com.grepho.cozydoubling.features.cafe.HOME_NOTIFICATIONS_OFF_TAG
import com.grepho.cozydoubling.features.cafe.NotificationsOffLine
import com.grepho.cozydoubling.features.cafe.PeopleLine
import com.grepho.cozydoubling.features.cafe.StampRow
import com.grepho.cozydoubling.features.cafe.homePromptText
import com.grepho.cozydoubling.features.cafe.startFocusLabel
import com.grepho.cozydoubling.features.home.HOME_PROMPT_TAG
import com.grepho.cozydoubling.features.home.HOME_SCROLL_TAG
import com.grepho.cozydoubling.features.home.HOME_START_FOCUS_TAG
import com.grepho.cozydoubling.features.home.HomePage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * [CAFE-08] The compact shared focus hour card keeps Start Focus on screen. Home is drawn in the
 * space a 360×640dp phone leaves it (640dp minus the 24dp status bar and the 80dp bottom bar), with
 * the real top bar, in the Later, Soon and On states and with the notifications nudge on the card.
 */
@RunWith(AndroidJUnit4::class)
class SharedFocusHourLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val now = System.currentTimeMillis()
    private val minute = 60_000L
    private val hour = 60 * minute

    private val later = CafeUiState(
        phase = CafePhase.Later(now + 3 * hour, 3 * hour),
        hour = CafeHourWindow(now + 3 * hour, now + 4 * hour),
        seatsSaved = 4,
        peopleLine = PeopleLine.OthersSaid(4),
        leafMultiplier = 3,
        stamps = StampRow(0, 10, 15, NextCardReward.Theme(null)),
        showNudgeOnCard = true
    )
    private val soon = later.copy(
        phase = CafePhase.Soon(now + 25 * minute, 25 * minute),
        hour = CafeHourWindow(now + 25 * minute, now + 85 * minute),
        mySeat = true,
        peopleLine = PeopleLine.MeAndOthers(3)
    )
    private val on = later.copy(
        phase = CafePhase.Open(now + 40 * minute, 40 * minute),
        hour = CafeHourWindow(now - 20 * minute, now + 40 * minute),
        peopleInRoom = 7,
        peopleLine = PeopleLine.Focusing(7),
        faces = listOf(CafeFace("AL", 0), CafeFace("G", 3), CafeFace("BK", 5), CafeFace("MZ", 7)),
        moreFaces = 3
    )
    private val states = listOf("Later" to later, "Soon" to soon, "On" to on)

    private val portrait = 360 to 536
    private val landscape = 640 to 256

    @Composable
    private fun Home(state: CafeUiState, fontScale: Float, compactHeight: Boolean, locale: Locale?) {
        val base = LocalContext.current
        val baseConfiguration = LocalConfiguration.current
        val localized = if (locale == null) base else base.createConfigurationContext(
            Configuration(baseConfiguration).apply { setLocale(locale) }
        )
        CompositionLocalProvider(
            LocalContext provides localized,
            LocalResources provides localized.resources,
            LocalConfiguration provides localized.resources.configuration,
            LocalDensity provides Density(LocalDensity.current.density, fontScale)
        ) {
            MaterialTheme {
                HomePage(
                    topBar = { CozyTopBar(appName = "Cozy Doubling", currencyCount = 1280, onShopClick = {}, onSettingsClick = {}) },
                    onFocusClick = {},
                    cafeCard = {
                        CafeHomeCardContent(
                            state = state,
                            onOpenDetails = {},
                            onToggleSeat = {},
                            onNudgeTurnOn = {},
                            onNudgeNotNow = {},
                            modifier = Modifier.padding(top = 8.dp),
                            compactHeight = compactHeight
                        )
                    },
                    footer = { if (state.showNotificationsOffLine) NotificationsOffLine(onTurnOn = {}) },
                    startLabel = startFocusLabel(state),
                    prompt = homePromptText(state)
                )
            }
        }
    }

    /** createComposeRule allows one setContent per test, so the state changes underneath it. */
    private fun showEach(
        size: Pair<Int, Int>,
        fontScale: Float,
        compact: Boolean,
        locale: Locale?,
        cases: List<Pair<String, CafeUiState>> = states,
        check: (String) -> Unit
    ) {
        var current by mutableStateOf(cases.first().second)
        composeRule.setContent {
            Box(Modifier.size(size.first.dp, size.second.dp)) {
                Home(current, fontScale, compact, locale)
            }
        }
        for ((name, state) in cases) {
            current = state
            composeRule.waitForIdle()
            check(name)
        }
    }

    @Test
    fun startFocusIsFullyVisibleWithoutScrollingOnA360x640PhoneInEveryState() {
        showEach(portrait, fontScale = 1f, compact = false, locale = null) { name ->
            val button = composeRule.onNodeWithTag(HOME_START_FOCUS_TAG).fetchSemanticsNode()
            val screen = with(composeRule.density) { Rect(0f, 0f, portrait.first.dp.toPx(), portrait.second.dp.toPx()) }
            val bounds = button.boundsInRoot
            assertTrue("$name: Start Focus is cut off at $bounds (screen $screen)",
                bounds.top >= screen.top && bounds.bottom <= screen.bottom && bounds.left >= 0f && bounds.right <= screen.right)
            composeRule.onNodeWithTag(HOME_START_FOCUS_TAG).assertIsDisplayed()

            // At 100% font the button's label stays on one line: it moves under the chips rather
            // than squeezing next to them.
            composeRule.onAllNodes(
                hasAnyAncestor(hasTestTag("cafe_seat_button")) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
                useUnmergedTree = true
            ).fetchSemanticsNodes().forEach { label ->
                assertTrue("$name: \"${label.textOf()}\" wraps inside the button", label.layoutResult()?.lineCount == 1)
            }
            // The button looks small next to the chips, but its tap target is still 48×48dp.
            if (name != "On") {
                val touch = composeRule.onNodeWithTag("cafe_seat_button").fetchSemanticsNode().touchBoundsInRoot
                val min = with(composeRule.density) { 48.dp.toPx() } - 0.5f
                assertTrue("$name: the button's tap target is $touch, under 48×48dp", touch.width >= min && touch.height >= min)
            }
        }
    }

    /** [NOTIF-02]: notifications off, no nudge on the card, so Home's quiet bottom line shows instead. */
    private val notificationsOff = states.map { (name, state) ->
        name to state.copy(showNudgeOnCard = false, showNotificationsOffLine = true)
    }

    @Test
    fun notificationsOffLineSitsUnderThePromptAndLeavesStartFocusInView() {
        showEach(portrait, fontScale = 1f, compact = false, locale = null, cases = notificationsOff) { name ->
            val screen = with(composeRule.density) { Rect(0f, 0f, portrait.first.dp.toPx(), portrait.second.dp.toPx()) }
            val button = composeRule.onNodeWithTag(HOME_START_FOCUS_TAG).fetchSemanticsNode().boundsInRoot
            assertTrue("$name: Start Focus is cut off at $button (screen $screen)",
                button.top >= screen.top && button.bottom <= screen.bottom)
            val prompt = composeRule.onNodeWithTag(HOME_PROMPT_TAG).fetchSemanticsNode().unclippedBounds()
            val line = composeRule.onNodeWithTag(HOME_NOTIFICATIONS_OFF_TAG).fetchSemanticsNode().unclippedBounds()
            assertTrue("$name: the line $line is not under the prompt $prompt", line.top >= prompt.bottom - 0.5f)
            // On this small phone it sits just below the fold; Home scrolls to it.
            composeRule.onNodeWithTag(HOME_SCROLL_TAG).performScrollToNode(hasTestTag(HOME_NOTIFICATIONS_OFF_TAG))
            composeRule.onNodeWithTag(HOME_NOTIFICATIONS_OFF_TAG).assertIsDisplayed()
            checkNotificationsOffLineIsWhole(name, screen.right)
            composeRule.onNodeWithTag(HOME_SCROLL_TAG).performScrollToNode(hasTestTag("cafe_home_card"))
        }
    }

    @Test
    fun notificationsOffLineFitsInGermanAtLargeFont() {
        showEach(portrait, fontScale = 2f, compact = false, locale = Locale.GERMAN, cases = notificationsOff) { name ->
            val width = with(composeRule.density) { portrait.first.dp.toPx() }
            composeRule.onNodeWithTag(HOME_SCROLL_TAG).performScrollToNode(hasTestTag(HOME_NOTIFICATIONS_OFF_TAG))
            composeRule.onNodeWithTag(HOME_NOTIFICATIONS_OFF_TAG).assertIsDisplayed()
            checkNotificationsOffLineIsWhole(name, width)
        }
    }

    /** Its text is not cut off, nothing runs past the screen, and "Turn on" keeps a 48dp tap target. */
    private fun checkNotificationsOffLineIsWhole(name: String, screenRight: Float) {
        val inLine = hasAnyAncestor(hasTestTag(HOME_NOTIFICATIONS_OFF_TAG))
        val texts = composeRule.onAllNodes(inLine and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertTrue("$name: no text in the notifications line", texts.size >= 2)
        texts.forEach { node ->
            assertFalse("$name: ${node.textOf()} is cut off", node.overflows())
            val b = node.unclippedBounds()
            assertTrue("$name: ${node.textOf()} runs off the screen ($b)", b.left >= -0.5f && b.right <= screenRight + 0.5f)
        }
        val turnOn = composeRule.onAllNodes(inLine and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick), useUnmergedTree = true)
            .fetchSemanticsNodes().single().touchBoundsInRoot
        val min = with(composeRule.density) { 48.dp.toPx() } - 0.5f
        assertTrue("$name: Turn on's tap target is $turnOn, under 48dp tall", turnOn.height >= min)
    }

    @Test
    fun largeFontKeepsEveryCardTextWholeAndStartFocusReachable() =
        checkNothingCutOff(portrait, fontScale = 2f, compact = false, locale = null)

    @Test
    fun landscapeUsesTheCompactCardAndKeepsStartFocusReachable() =
        checkNothingCutOff(landscape, fontScale = 1f, compact = true, locale = null)

    @Test
    fun germanKeepsEveryCardTextWholeAndStartFocusReachable() =
        checkNothingCutOff(portrait, fontScale = 1f, compact = false, locale = Locale.GERMAN)

    @Test
    fun germanAtLargeFontInLandscapeStillFits() =
        checkNothingCutOff(landscape, fontScale = 2f, compact = true, locale = Locale.GERMAN)

    private fun checkNothingCutOff(size: Pair<Int, Int>, fontScale: Float, compact: Boolean, locale: Locale?) {
        showEach(size, fontScale, compact, locale) { name ->
            val inCard = hasAnyAncestor(hasTestTag("cafe_home_card"))
            val texts = composeRule.onAllNodes(inCard and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
                .fetchSemanticsNodes()
            assertTrue("$name: no text found in the card", texts.isNotEmpty())
            texts.forEach { node -> assertFalse("$name: text is cut off: ${node.textOf()}", node.overflows()) }
            // Nothing sticks out of the card either. (Unclipped bounds: Home may be scrolled.)
            val card = composeRule.onNodeWithTag("cafe_home_card").fetchSemanticsNode().unclippedBounds()
            texts.forEach { node ->
                val b = node.unclippedBounds()
                assertTrue("$name: ${node.textOf()} sticks out of the card ($b, card $card)",
                    b.left >= card.left - 0.5f && b.right <= card.right + 0.5f && b.top >= card.top - 0.5f && b.bottom <= card.bottom + 0.5f)
            }

            // The card's lines, chips, button and nudge never overlap each other.
            val parts = listOf("cafe_title", "cafe_people_line", "cafe_faces", "cafe_leaves_chip", "cafe_stamp_chip",
                "cafe_seat_button", "cafe_reward_hint", "cafe_card_nudge")
                .flatMap { tag -> composeRule.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().map { tag to it.unclippedBounds() } }
            for (i in parts.indices) for (j in i + 1 until parts.size) {
                val (a, ra) = parts[i]
                val (b, rb) = parts[j]
                if (a == "cafe_faces" && b == "cafe_people_line" || a == "cafe_people_line" && b == "cafe_faces") continue
                val overlap = ra.intersect(rb)
                assertTrue("$name: $a overlaps $b ($ra, $rb)", overlap.width <= 0.5f || overlap.height <= 0.5f)
            }
            if (compact) {
                assertTrue("$name: no people line in a compact height",
                    composeRule.onAllNodes(hasTestTag("cafe_people_line"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
            }

            composeRule.onNodeWithTag(HOME_SCROLL_TAG).performScrollToNode(hasTestTag(HOME_START_FOCUS_TAG))
            composeRule.onNodeWithTag(HOME_START_FOCUS_TAG).assertIsDisplayed()
        }
    }

    private fun SemanticsNode.textOf(): String =
        config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: "?"

    /** Where the node really is, even when Home is scrolled and part of it is clipped away. */
    private fun SemanticsNode.unclippedBounds(): Rect =
        Rect(positionInRoot, Size(size.width.toFloat(), size.height.toFloat()))

    private fun SemanticsNode.layoutResult(): TextLayoutResult? {
        val results = mutableListOf<TextLayoutResult>()
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        return results.firstOrNull()
    }

    /**
     * Cut off: it ran out of lines or height, a line ends in an ellipsis, or a line's glyphs are wider
     * than the text's own box. (TextLayoutResult.hasVisualOverflow can't be used: the paragraph is laid
     * out at the full width available and the box then shrinks to the text, so it reports every text
     * narrower than its parent as overflowing.)
     */
    private fun SemanticsNode.overflows(): Boolean {
        val r = layoutResult() ?: return false
        if (r.didOverflowHeight) return true
        return (0 until r.lineCount).any { line ->
            r.isLineEllipsized(line) || r.getLineRight(line) - r.getLineLeft(line) > r.size.width + 0.5f
        }
    }
}
