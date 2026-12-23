package app.klabs.kinetry.update

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.klabs.kinetry.R
import app.klabs.kinetry.core.update.Blocker
import app.klabs.kinetry.core.update.ForcedMode
import app.klabs.kinetry.core.update.UpdateDecision
import app.klabs.kinetry.ui.theme.KinetryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The update surfaces for TalkBack and touch (critique item 18). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class UpdateA11yTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int) = rule.activity.getString(id)

    private class Counting : UpdateActions {
        var leaves = 0
        var updates = 0
        var continues = 0
        override fun leave() { leaves++ }
        override fun update(forced: Boolean) { updates++ }
        override fun continueForNow() { continues++ }
    }

    private fun state(d: UpdateDecision, a: UpdateActions = UpdateActions.None, progress: Float? = null) =
        UpdateState(UpdateUi(d, Distribution.PLAY, progress, 12L * 1_048_576), "0.1.0", actions = a)

    @Test fun forcedScreenHasAHeadingAndAPaneTitle() {
        rule.setContent { KinetryTheme(darkTheme = false) { ForcedUpdateOverlay(state(UpdateDecision.Forced(ForcedMode.READY))) } }
        rule.onNode(isHeading() and hasText(str(R.string.forced_title))).assertIsDisplayed()
        val panes = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNodes()
        assertTrue(panes.any { it.config.getOrNull(SemanticsProperties.PaneTitle) == str(R.string.forced_title) })
    }

    @Test fun backSendsTheTaskToTheBack() {
        val a = Counting()
        rule.setContent { KinetryTheme(darkTheme = false) { ForcedUpdateOverlay(state(UpdateDecision.Forced(ForcedMode.READY), a)) } }
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(1, a.leaves)
        // The screen is still there: Back never skips it.
        rule.onNodeWithText(str(R.string.forced_update_now)).assertIsDisplayed().performClick()
        assertEquals(1, a.updates)
    }

    @Test fun continueForNowOnlyWhenItTrulyCantUpdate() {
        val a = Counting()
        // (A forced download offers it only once it stops moving: aStalledForcedDownloadLetsTheUserGo.)
        for (d in listOf(UpdateDecision.Forced(ForcedMode.READY), UpdateDecision.Forced(ForcedMode.OPEN_PLAY), UpdateDecision.Forced(ForcedMode.RESTART))) {
            rule.activity.setContentForTest { KinetryTheme(darkTheme = false) { ForcedUpdateScreen(state(d, a)) } }
            rule.waitForIdle()
            assertTrue("$d", rule.onAllNodes(hasTextExactly(str(R.string.forced_continue))).fetchSemanticsNodes().isEmpty())
        }
        for (b in Blocker.entries - Blocker.NEEDS_STORE) {
            rule.activity.setContentForTest { KinetryTheme(darkTheme = false) { ForcedUpdateScreen(state(UpdateDecision.ForcedUnavailable(b), a)) } }
            rule.waitForIdle()
            assertEquals("$b", 1, rule.onAllNodes(hasTextExactly(str(R.string.forced_continue))).fetchSemanticsNodes().size)
        }
    }

    @Test fun everyTargetIsAtLeast48dp() {
        for (d in listOf(UpdateDecision.Forced(ForcedMode.READY), UpdateDecision.ForcedUnavailable(Blocker.OFFLINE), UpdateDecision.SoftCard(9), UpdateDecision.Countdown(2), UpdateDecision.Restart)) {
            rule.activity.setContentForTest {
                KinetryTheme(darkTheme = false) {
                    if (forcedShown(state(d).ui)) ForcedUpdateScreen(state(d)) else UpdateHomeCard(state(d))
                }
            }
            rule.waitForIdle()
            val density = rule.activity.resources.displayMetrics.density
            val nodes = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
            assertTrue("$d has buttons", nodes.isNotEmpty())
            for (n in nodes) assertTrue("$d: ${n.config} is ${n.size.height / density}dp", n.size.height / density >= 47.5f)
        }
    }

    @Test fun progressIsAnnouncedOnlyAtEachQuarter() {
        var p by mutableFloatStateOf(0f)
        rule.setContent { KinetryTheme(darkTheme = false) { TickProgress(p) } }
        val heard = mutableListOf<String>()
        for (i in 0..100) {
            p = i / 100f
            rule.waitForIdle()
            val live = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)).fetchSemanticsNodes().single()
            val said = live.config[SemanticsProperties.ContentDescription].single()
            if (heard.lastOrNull() != said) heard += said
        }
        assertEquals(listOf(0, 25, 50, 75, 100).map { rule.activity.getString(R.string.update_a11y_progress, it) }, heard)
    }

    @Test fun theRestartRowStays() {
        rule.mainClock.autoAdvance = false
        rule.setContent { KinetryTheme(darkTheme = false) { UpdateHomeCard(state(UpdateDecision.Restart)) } }
        rule.mainClock.advanceTimeBy(60_000)
        rule.onNodeWithText(str(R.string.update_restart)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.update_restart_row)).assertIsDisplayed()
    }

    /** Offline mid-download: the bar stops; after STALL_MS without progress the forced screen lets the user go. */
    @Test fun aStalledForcedDownloadLetsTheUserGo() {
        rule.mainClock.autoAdvance = false
        val a = Counting()
        rule.setContent { KinetryTheme(darkTheme = false) { ForcedUpdateScreen(state(UpdateDecision.Forced(ForcedMode.DOWNLOADING), a, progress = 0.42f)) } }
        rule.mainClock.advanceTimeBy(5_000)
        assertTrue(rule.onAllNodes(hasTextExactly(str(R.string.forced_continue))).fetchSemanticsNodes().isEmpty())
        rule.mainClock.advanceTimeBy(STALL_MS)
        rule.onNode(hasTextExactly(str(R.string.forced_continue))).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.forced_stalled)).assertIsDisplayed()
        // "Back up my data" is there in every mode.
        rule.onNodeWithText(str(R.string.forced_backup)).assertIsDisplayed()
    }

    private fun hasTextExactly(t: String) = SemanticsMatcher("text is $t") { n ->
        n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == t } == true
    }
}

/** Replaces the activity's content (several states in one test). */
private fun ComponentActivity.setContentForTest(content: @androidx.compose.runtime.Composable () -> Unit) {
    setContent(content = content)
}
