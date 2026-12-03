package com.grepho.cozydoubling

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.grepho.cozydoubling.core.components.CozyTopBar
import com.grepho.cozydoubling.core.components.TOP_BAR_TITLE_TAG
import com.grepho.cozydoubling.core.validation.TextLimits
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The top bar on a 360dp phone at 100% and at the largest font the app allows: "Cozy Doubling" stays on
 * one line, is not cut off, and keeps clear of the Leaves pill even with a five-digit balance.
 */
@RunWith(AndroidJUnit4::class)
class TopBarLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun appNameStaysOnOneLineClearOfTheLeavesPill() {
        var fontScale by mutableFloatStateOf(1f)
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MaterialTheme {
                    Box(Modifier.width(360.dp)) {
                        CozyTopBar(appName = "Cozy Doubling", currencyCount = 12_345, onShopClick = {}, onSettingsClick = {})
                    }
                }
            }
        }
        for (scale in listOf(1f, TextLimits.MAX_FONT_SCALE)) {
            fontScale = scale
            composeRule.waitForIdle()
            val case = "at ${(scale * 100).toInt()}%"

            val title = composeRule.onNodeWithTag(TOP_BAR_TITLE_TAG, useUnmergedTree = true).fetchSemanticsNode()
            val layout = title.textLayout()
            assertTrue("$case: the app name has ${layout.lineCount} lines", layout.lineCount == 1)
            assertTrue("$case: the app name is cut off", !layout.didOverflowWidth && !layout.didOverflowHeight)

            val pill = composeRule.onNodeWithTag("top_bar_leaves").fetchSemanticsNode().bounds()
            val gap = with(composeRule.density) { 4.dp.toPx() }
            assertTrue("$case: the app name ${title.bounds()} runs into the Leaves pill $pill", title.bounds().right <= pill.left - gap)
        }
    }

    private fun SemanticsNode.bounds(): Rect = Rect(positionInRoot, Size(size.width.toFloat(), size.height.toFloat()))

    private fun SemanticsNode.textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        return results.single()
    }
}
