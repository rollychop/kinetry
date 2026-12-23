package app.klabs.kinetry.diet

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import app.klabs.kinetry.ui.kit.fitToWidth
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * D2 UI R1: at 1.3× and 1.6× text the energy arc's number and its one-line caption are shrunk to the arc's
 * inner width instead of being cut with "…" (the arc's own semantics are one description, so this checks the
 * fitting rule the arc uses).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ArcCaptionFitTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun captionAndNumberFitTheArcAtBigText() {
        val results = mutableListOf<String>()
        rule.setContent {
            val base = LocalDensity.current
            for (scale in listOf(1.3f, 1.6f, 2f)) {
                CompositionLocalProvider(LocalDensity provides Density(base.density, scale)) {
                    KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
                        val measurer = rememberTextMeasurer()
                        // The 184dp arc's inner column is 136dp; caption room 90% of it, number room 78%.
                        val inner = with(LocalDensity.current) { androidx.compose.ui.unit.Dp(136f).roundToPx() }
                        for ((text, style, room) in listOf(
                            Triple("OF\u00A0≈2,150", Kt.type.annotation, (inner * 0.9f).toInt()),
                            Triple("≈1,024", Kt.type.numeralM, (inner * 0.78f).toInt()),
                            Triple("≈12,345", Kt.type.numeralM, (inner * 0.78f).toInt()),
                        )) {
                            val fitted = fitToWidth(text, style, room)
                            val w = measurer.measure(text, fitted, softWrap = false, maxLines = 1).size.width
                            if (w > room) results += "$text at $scale×: $w > $room"
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        assertTrue(results.joinToString(), results.isEmpty())
    }
}
