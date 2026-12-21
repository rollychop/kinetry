package app.klabs.kinetry.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.ui.glyph.LocalFreezeGlyphs
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.STICKY_BAR_TAG
import app.klabs.kinetry.ui.kit.stickyBarPadding
import app.klabs.kinetry.ui.screens.FirstRunScreen
import app.klabs.kinetry.ui.screens.PlanBuilderScreen
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The sticky-bar rule (UI re-check major 3): scrolled to the end, a screen's last item stops at least
 * 16dp above its sticky bar, never under it, at 1.0x and 1.6x text.
 */
abstract class StickyBarBase {
    @get:Rule val rule = createComposeRule()

    private fun show(content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
                CompositionLocalProvider(LocalFreezeGlyphs provides true) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
    }

    private fun leaves(n: SemanticsNode): List<SemanticsNode> = if (n.children.isEmpty()) listOf(n) else n.children.flatMap(::leaves)

    /** Scrolls the screen's vertical list to its end and checks its lowest item against the bar. */
    private fun assertEndsAboveTheBar(name: String) {
        val list = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_000_000f) }
        rule.mainClock.advanceTimeBy(1_000)
        val node = list.fetchSemanticsNode()
        val lowest = leaves(node).filter { it.boundsInRoot.height > 0f }.maxOf { it.boundsInRoot.bottom }
        val bar = rule.onNodeWithTag(STICKY_BAR_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val gap = with(rule.density) { 16.dp.toPx() }
        assertTrue("$name: last item ends at $lowest, the bar starts at ${bar.top}", lowest <= bar.top - gap + 1f)
    }

    @Test fun theKitHelperKeepsTheLastItemClear() {
        show {
            KtScreen(stickyBar = { Box(Modifier.fillMaxWidth().height(120.dp)) }) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).stickyBarPadding()) {
                    repeat(30) { androidx.compose.material3.Text("Row $it", Modifier.fillMaxWidth().height(56.dp)) }
                }
            }
        }
        assertEndsAboveTheBar("kit")
    }

    @Test fun planBuilder() {
        show { PlanBuilderScreen(M2Fixtures.customPlan, TestData.repo, 90, {}, {}, onDelete = {}) }
        assertEndsAboveTheBar("plan builder")
    }

    @Test fun firstRunBasics() {
        show { FirstRunScreen(AppSettings(), {}, initialStep = 2) }
        assertEndsAboveTheBar("first run")
    }

    @Test fun playerHold() {
        show {
            app.klabs.kinetry.ui.player.PlayerScreen(
                M2Fixtures.hold.first, { M2Fixtures.hold.second }, M2Fixtures.env(), app.klabs.kinetry.ui.player.PlayerActions.None,
                summary = null, onSave = {}, onDiscard = {}, onCamera = {},
            )
        }
        assertEndsAboveTheBar("hold")
    }

    @Test fun playerStrength() {
        show {
            app.klabs.kinetry.ui.player.PlayerScreen(
                M2Fixtures.strength.first, { M2Fixtures.strength.second }, M2Fixtures.env(), app.klabs.kinetry.ui.player.PlayerActions.None,
                summary = null, onSave = {}, onDiscard = {}, onCamera = {},
            )
        }
        assertEndsAboveTheBar("strength")
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class StickyBarTest : StickyBarBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 1.6f)
class StickyBarTestBig : StickyBarBase()
