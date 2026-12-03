package com.grepho.cozydoubling

import android.content.res.Configuration
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.grepho.cozydoubling.core.validation.TextLimits
import com.grepho.cozydoubling.features.oasis.OASIS_TAB_BADGE_TAG
import com.grepho.cozydoubling.features.oasis.OASIS_TAB_LABEL_TAG
import com.grepho.cozydoubling.features.oasis.OasisTabLabel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * The Oasis sub-tabs on a 360dp phone, in every app language, at 100% and at the largest font the
 * app allows: the pending-requests count sits beside "Friends" and never covers it ("Frien①"),
 * and no label runs past its tab.
 */
@RunWith(AndroidJUnit4::class)
class OasisTabsLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val languages = listOf("en", "de", "es", "fr", "it", "tr")

    private fun titles(language: String): List<String> {
        val localized = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        )
        return listOf(R.string.tab_shop, R.string.tab_journey, R.string.tab_friends).map(localized::getString)
    }

    @Test
    fun friendsBadgeSitsBesideItsLabelInEveryLanguage() {
        var titles by mutableStateOf(titles("en"))
        var fontScale by mutableStateOf(1f)
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MaterialTheme {
                    SecondaryTabRow(selectedTabIndex = 2, modifier = Modifier.width(360.dp)) {
                        titles.forEachIndexed { index, title ->
                            Tab(selected = index == 2, onClick = {}) {
                                OasisTabLabel(title = title, selected = index == 2, badgeCount = if (index == 2) 12 else 0)
                            }
                        }
                    }
                }
            }
        }
        for (language in languages) {
            for (scale in listOf(1f, TextLimits.MAX_FONT_SCALE)) {
                titles = titles(language)
                fontScale = scale
                composeRule.waitForIdle()
                val case = "$language at ${(scale * 100).toInt()}%"

                val tabs = composeRule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
                    .fetchSemanticsNodes().map { it.unclippedBounds() }.sortedBy { it.left }
                val labels = composeRule.onAllNodesWithTag(OASIS_TAB_LABEL_TAG, useUnmergedTree = true)
                    .fetchSemanticsNodes().sortedBy { it.positionInRoot.x }
                assertTrue("$case: expected 3 tabs and labels", tabs.size == 3 && labels.size == 3)
                labels.forEachIndexed { index, label ->
                    val box = label.unclippedBounds()
                    assertTrue("$case: '${label.text()}' is cut off", !label.overflows())
                    assertTrue("$case: '${label.text()}' $box runs past its tab ${tabs[index]}", tabs[index].contains(box))
                }

                val friends = labels[2].unclippedBounds()
                val badge = composeRule.onNodeWithTag(OASIS_TAB_BADGE_TAG, useUnmergedTree = true).fetchSemanticsNode().unclippedBounds()
                assertTrue("$case: the badge $badge covers '${labels[2].text()}' $friends", badge.left >= friends.right - 0.5f)
                assertTrue("$case: the badge $badge runs past its tab ${tabs[2]}", tabs[2].contains(badge))
            }
        }
    }

    private fun Rect.contains(other: Rect): Boolean =
        other.left >= left - 0.5f && other.right <= right + 0.5f && other.top >= top - 0.5f && other.bottom <= bottom + 0.5f

    private fun SemanticsNode.unclippedBounds(): Rect = Rect(positionInRoot, Size(size.width.toFloat(), size.height.toFloat()))

    private fun SemanticsNode.text(): String =
        config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()

    private fun SemanticsNode.overflows(): Boolean {
        val results = mutableListOf<TextLayoutResult>()
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        val r = results.firstOrNull() ?: return false
        if (r.didOverflowHeight) return true
        return (0 until r.lineCount).any { line ->
            r.isLineEllipsized(line) || r.getLineRight(line) - r.getLineLeft(line) > r.size.width + 0.5f
        }
    }
}
