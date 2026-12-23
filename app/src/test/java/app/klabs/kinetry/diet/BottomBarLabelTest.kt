package app.klabs.kinetry.diet

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.ui.kit.BottomItem
import app.klabs.kinetry.ui.kit.KtBottomBar
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.fitBottomLabels
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The bottom bar with five tabs (docs/diet-plan.md §4.3): at 360dp and 411dp, English and Hindi, 1.0, 1.3 and
 * 1.6× text, five and four tabs: no label breaks inside a word, none is clipped, every tab is at least 48dp and
 * its content description is its label.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class BottomBarLabelTest {
    @get:Rule val rule = createComposeRule()

    private val english = listOf("Today", "Food", "Library", "Progress", "Plans")
    private val hindi = listOf("आज", "खाना", "लाइब्रेरी", "प्रगति", "प्लान")

    private var width by mutableStateOf(360)
    private var scale by mutableStateOf(1f)
    private var labels by mutableStateOf(english)

    private fun show() {
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, scale)) {
                KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
                    Box(Modifier.width(width.dp)) {
                        val icons = listOf(KtIcons.Today, KtIcons.Food, KtIcons.Library, KtIcons.Progress, KtIcons.Plans)
                        KtBottomBar(labels.mapIndexed { i, l -> BottomItem(l, l, icons[i]) }, labels.first()) {}
                    }
                }
            }
        }
    }

    private fun check(w: Int, s: Float, ls: List<String>) {
        // A fresh composition per case: the rule's content reads these when (re)composed.
        width = w; scale = s; labels = ls
    }

    private fun layout(label: String): TextLayoutResult {
        val node = rule.onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes()
            .first { it.config.contains(SemanticsActions.GetTextLayoutResult) }
        val out = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
        return out.single()
    }

    @Test fun fitRuleNeverGoesBelowTheDefaultSize() {
        // "Progress" is ~63.4dp wide at 1.0× (§4.3); a 68dp slot at 1.6× text fits only near 1.07×.
        val widthAt = { t: String, k: Float -> t.length * 7.9f * 1.6f * k }
        val fit = fitBottomLabels(english, 1.6f, 68f, widthAt)
        assertTrue(fit.factor >= 1f / 1.6f - 1e-3f)
        assertFalse(fit.wrap)
        assertTrue(english.all { widthAt(it, fit.factor) <= 68f })
        // Nothing fits even at 1.0×: wrap at spaces, and a lone word shrinks (to 12sp at most).
        val tight = fitBottomLabels(listOf("Very long label"), 1f, 40f) { t, k -> t.length * 8f * k }
        assertTrue(tight.wrap)
        assertTrue(tight.factor >= 0.8f - 1e-3f)
    }

    private fun assertLabels(ls: List<String>, five: Boolean) {
        val shown = if (five) ls else ls.filterIndexed { i, _ -> i != 1 }
        shown.forEach { l ->
            val t = layout(l)
            // Not cut: no line dropped, and every line's ink ends inside the label's box.
            val widest = (0 until t.lineCount).maxOf { t.getLineRight(it) - t.getLineLeft(it) }
            val info = "$width dp, $scale×: lines ${t.lineCount}, widest $widest px in ${t.size.width} px"
            assertFalse("$l loses a line ($info)", t.multiParagraph.didExceedMaxLines)
            assertTrue("$l is clipped ($info)", widest <= t.size.width + 1f)
            for (line in 0 until t.lineCount - 1) {
                val end = t.getLineEnd(line, visibleEnd = false)
                assertTrue("$l breaks inside a word at $width dp, $scale×", end > 0 && l[end - 1].isWhitespace())
            }
            val tab = rule.onAllNodesWithText(l).fetchSemanticsNodes().first()
            assertEquals(l, tab.config[SemanticsProperties.ContentDescription].single())
            val h = with(rule.density) { tab.size.height.toDp() }
            val w = with(rule.density) { tab.size.width.toDp() }
            assertTrue("$l tab is ${w}x$h", h >= 48.dp && w >= 48.dp)
        }
    }

    @Test fun allCases() {
        show()
        for (w in listOf(360, 411)) for (s in listOf(1f, 1.3f, 1.6f)) for ((ls, five) in listOf(english to true, hindi to true, english to false, hindi to false)) {
            check(w, s, if (five) ls else ls.filterIndexed { i, _ -> i != 1 })
            rule.waitForIdle()
            assertLabels(ls, five)
        }
    }
}
