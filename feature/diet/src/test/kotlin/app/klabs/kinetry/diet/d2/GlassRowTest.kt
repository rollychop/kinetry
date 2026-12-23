package app.klabs.kinetry.diet.d2

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.ui.kit.GlassRow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * GlassRow (docs/diet-plan.md §4.2, R15): two rows of 5 48dp glasses; tap k sets k, tapping the last filled glass
 * sets k − 1; TalkBack sees one adjustable node with increase and decrease actions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class GlassRowTest {
    @get:Rule val rule = createComposeRule()
    private var count = 0

    private fun show(start: Int) {
        count = start
        rule.setContent {
            Themed {
                var filled by remember { mutableIntStateOf(start) }
                GlassRow(filled, 10, { filled = it; count = it }, label = "Water", description = "$filled of 10 glasses")
            }
        }
    }

    /** The centre of glass [k] (1-based): 48dp cells, 8dp gaps, rows of 5. */
    private fun centre(k: Int): Offset {
        val i = k - 1
        val x = (i % 5) * 56 + 24
        val y = (i / 5) * 56 + 24
        return with(rule.density) { Offset(x.dp.toPx(), y.dp.toPx()) }
    }

    @Test fun oneAdjustableNode() {
        show(5)
        val nodes = rule.onAllNodesWithContentDescription("Water").fetchSemanticsNodes()
        assertEquals(1, nodes.size, "the glasses are one node")
        val n = nodes.single()
        assertEquals("5 of 10 glasses", n.config[SemanticsProperties.StateDescription])
        assertEquals(0, n.children.size, "glasses are hidden from TalkBack")
        assertNotNull(n.config.getOrNull(SemanticsActions.SetProgress))
        val actions = n.config[SemanticsActions.CustomActions]
        assertEquals(2, actions.size)
        actions[0].action()
        rule.waitForIdle()
        assertEquals(6, count)
        rule.onAllNodesWithContentDescription("Water").fetchSemanticsNodes().single().config[SemanticsActions.CustomActions][1].action()
        rule.waitForIdle()
        assertEquals(5, count)
    }

    @Test fun tapRules() {
        show(2)
        val row = rule.onNode(hasContentDescription("Water"))
        row.performTouchInput { click(centre(7)) }
        rule.waitForIdle()
        assertEquals(7, count, "tap glass 7 sets 7 (second row)")
        row.performTouchInput { click(centre(7)) }
        rule.waitForIdle()
        assertEquals(6, count, "tapping the last filled glass sets k − 1")
        row.performTouchInput { click(centre(3)) }
        rule.waitForIdle()
        assertEquals(3, count)
    }
}
