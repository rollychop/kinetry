package app.klabs.kinetry.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.klabs.kinetry.ui.kit.PillStepper
import app.klabs.kinetry.ui.kit.ReorderList
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Steppers (code review #1) and reorder actions (code review #6). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class KitInteractionTest {
    @get:Rule val rule = createComposeRule()

    private var value by mutableIntStateOf(2)

    private fun stepper() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
                PillStepper(value, { value = it }, 1..20, "$value sets", "sets")
            }
        }
        rule.mainClock.advanceTimeBy(100)
    }

    private fun minus() = rule.onNodeWithContentDescription("Decrease sets")
    private fun plus() = rule.onNodeWithContentDescription("Increase sets")

    @Test fun aTapStepsOnceOnRelease() {
        stepper()
        minus().performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(100)
        assertEquals("nothing on finger-down", 2, value)
        minus().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(100)
        assertEquals(1, value)
    }

    @Test fun aStepToTheLimitLeavesNoRepeatRunning() {
        stepper()
        minus().performClick()
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals(1, value)
        plus().performClick()
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals(2, value)
    }

    @Test fun holdingRepeatsAfterTheDelayAndStopsOnRelease() {
        stepper()
        plus().performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(300)
        assertEquals(2, value)
        rule.mainClock.advanceTimeBy(600)
        assertTrue("repeats after 400 ms, got $value", value > 3)
        plus().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(50)
        val after = value
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals(after, value)
    }

    @Test fun moveActionsSitOnTheFocusableRow() {
        rule.setContent {
            KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
                var items by remember { mutableStateOf(listOf("Alpha", "Beta", "Gamma")) }
                ReorderList(items, { it }, onMove = { from, to ->
                    items = items.toMutableList().also { it.add(to, it.removeAt(from)) }
                }) { _, item, _, actions ->
                    Row(Modifier.clickable { }.then(actions)) { Text(item) }
                }
            }
        }
        val labels = rule.onNodeWithText("Beta", useUnmergedTree = false).fetchSemanticsNode()
            .config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }
        assertEquals(listOf("Move up", "Move down"), labels)
    }
}
