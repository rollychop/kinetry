package app.klabs.kinetry.ui.replay

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import app.klabs.kinetry.ui.CueText
import app.klabs.kinetry.ui.ReplayFixtures
import app.klabs.kinetry.ui.TestData
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** TalkBack on the replay: the summary first, the scrubber's state and its rep actions, named controls. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class ReplayScreenTest {
    @get:Rule val rule = createComposeRule()

    private val feeds by lazy { ReplayFixtures.squats(TestData.repo) }

    private fun show(playhead: Long, reduce: Boolean = false) {
        rule.setContent {
            KinetryTheme(darkTheme = true, reduceMotion = if (reduce) ReduceMotionChoice.ON else ReduceMotionChoice.OFF) {
                ReplayScreen(feeds, TestData.repo.exercise("squat"), true, CueText.English, {}, initialPlayheadMs = playhead, initialPlaying = false)
            }
        }
    }

    private fun state(): String = rule.onNodeWithContentDescription("Position").fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    @Test fun summaryScrubberAndRepJumps() {
        val a = feeds.timeline.attempts
        show(a[1].startMs + 200)
        val counted = a.count { it.counted }
        val not = a.count { !it.counted }
        rule.onNode(SemanticsMatcher("summary") { n ->
            n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.contains("Motion replay of") && it.contains("$counted reps counted") && it.contains("$not not counted") }
        }).assertExists()
        assertTrue(state(), state().endsWith("rep 2"))
        rule.onNodeWithContentDescription("Next rep").performClick()
        rule.waitForIdle()
        assertTrue(state(), state().endsWith("rep 3"))
        // The scrubber's own actions move between reps too.
        val node = rule.onNodeWithContentDescription("Position")
        val actions = node.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Next rep", "Previous rep"), actions.map { it.label })
        node.assert(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        node.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        rule.waitForIdle()
        assertTrue(state(), state().startsWith("0:00 of"))
        rule.onNodeWithContentDescription("Play").assertExists()
        rule.onNodeWithContentDescription("Previous rep").assertExists()
    }

    @Test fun aPartialReplaySaysWhatIsMissingAndTalkBackHearsIt() {
        val cut = ReplayFixtures.squats(TestData.repo, cutBytes = 300)
        rule.setContent {
            KinetryTheme(darkTheme = true) {
                ReplayScreen(cut, TestData.repo.exercise("squat"), true, CueText.English, {}, initialPlayheadMs = 0, initialPlaying = false)
            }
        }
        rule.onNode(SemanticsMatcher("partial summary") { n ->
            n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.contains("Motion replay of") && it.contains("The end of this set wasn't saved.") }
        }).assertExists()
    }
}
