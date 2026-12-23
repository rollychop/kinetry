package app.klabs.kinetry.diet.d2

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.ui.kit.KtTabs
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The shared KtTabs (core:designsystem, changed in D2 to shrink a long word instead of splitting it) outside the
 * diet screens. Nothing outside the Food tab uses KtTabs on this branch, so it is checked on its own with labels
 * like the training screens': one Tab node per option, exactly one selected, a click selects, 48dp targets, and no
 * label broken inside a word or cut off, at 1.0× and 1.6× text, 360dp, English and Hindi.
 */
abstract class TesterKtTabsBase(private val labels: List<String>) {
    @get:Rule val rule = createComposeRule()

    private fun show(fontScale: Float) {
        rule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
                Themed {
                    var sel by remember { mutableStateOf(0) }
                    KtTabs(labels.mapIndexed { i, l -> i to l }, sel, { sel = it })
                }
            }
        }
        rule.waitForIdle()
    }

    private val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun check(fontScale: Float) {
        show(fontScale)
        val tabs = rule.onAllNodes(isTab).fetchSemanticsNodes()
        assertEquals(labels.size, tabs.size)
        assertEquals(listOf(true, false, false), tabs.map { it.config.getOrElse(SemanticsProperties.Selected) { false } })
        val minPx = with(rule.density) { 48.dp.toPx() } - 1
        tabs.forEach { assertTrue(it.size.height >= minPx, "tab under 48dp: ${it.size}") }
        for (label in labels) {
            val node = rule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
            val results = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            val layout = results.single()
            val info = "lines ${layout.lineCount}, widest ${(0 until layout.lineCount).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }} px in ${layout.size.width}×${layout.size.height} px, font ${layout.layoutInput.style.fontSize}"
            assertTrue(layout.lineCount <= 2, "'$label' takes ${layout.lineCount} lines at $fontScale×: $info")
            // Not hasVisualOverflow: the line's right edge sits up to a pixel past the measured width (trailing
            // letter spacing), which flags overflow with nothing visible cut. A real cut is a third line or a wider line.
            assertFalse(layout.didOverflowHeight, "'$label' loses a line at $fontScale×: $info")
            val widest = (0 until layout.lineCount).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
            assertTrue(widest <= layout.size.width + 2f, "'$label' is cut off at $fontScale×: $info")
            for (line in 0 until layout.lineCount - 1) {
                val end = layout.getLineEnd(line)
                val splitInWord = end in 1 until label.length && !label[end - 1].isWhitespace() && !label[end].isWhitespace()
                assertFalse(splitInWord, "'$label' breaks inside a word at $fontScale×: '${label.substring(0, end)}|${label.substring(end)}' ($info)")
            }
        }
        rule.onNodeWithText(labels[2]).performClick()
        rule.waitForIdle()
        val after = rule.onAllNodes(isTab).fetchSemanticsNodes().map { it.config.getOrElse(SemanticsProperties.Selected) { false } }
        assertEquals(listOf(false, false, true), after)
    }

    @Test fun normalText() = check(1.0f)
    @Test fun largeText() = check(1.3f)
    @Test fun largestText() = check(1.6f)
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class TesterKtTabsTest : TesterKtTabsBase(listOf("Strength", "Mobility", "Favourites"))

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class TesterKtTabsTwoWordTest : TesterKtTabsBase(listOf("This week", "Last month", "All workouts"))

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class TesterKtTabsHindiTest : TesterKtTabsBase(listOf("ताकत", "मोबिलिटी", "पसंदीदा व्यायाम"))
