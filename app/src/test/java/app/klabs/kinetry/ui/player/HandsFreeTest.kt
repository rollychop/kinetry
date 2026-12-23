package app.klabs.kinetry.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.SetAdvance
import app.klabs.kinetry.core.log.WorkKind
import app.klabs.kinetry.data.HANDS_FREE_FLOOR
import app.klabs.kinetry.data.HANDS_FREE_POCKET
import app.klabs.kinetry.ui.theme.KinetryTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The hands-free screen (critique R16): gestures per mode, the TalkBack actions, and brightness put back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class HandsFreeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val t0 = 1_766_000_000_000L
    private val state = Player.start(
        PlayerSource("Test"),
        listOf(PlayerEntry(1, "push_up", WorkKind.STRENGTH, sets = 3, repsMin = 10, repsMax = 10, restSec = 60, startReps = 10)),
        t0, advance = SetAdvance.ASK,
    )

    private class Counts : PlayerActions by PlayerActions.None {
        var done = 0
        var toggles = 0
        override fun done() { done++ }
        override fun toggleGuide() { toggles++ }
    }

    private fun show(mode: String, actions: Counts, onExit: () -> Unit = {}) {
        rule.setContent {
            KinetryTheme(darkTheme = true) {
                HandsFreeScreen(state, { t0 }, mode, actions, onPickMode = {}, onExit = onExit, still = true)
            }
        }
        rule.waitForIdle()
    }

    @Test fun floorDoubleTapIsDoneAndAOneSecondHoldPauses() {
        val a = Counts()
        var exits = 0
        show(HANDS_FREE_FLOOR, a) { exits++ }
        rule.onNodeWithTag(HandsFreeTags.SCREEN).performTouchInput { doubleClick(center) }
        rule.waitForIdle()
        assertEquals(1, a.done)
        // A short press is not a pause; one held for a second is.
        rule.onNodeWithTag(HandsFreeTags.SCREEN).performTouchInput { down(center); advanceEventTime(400); up() }
        rule.waitForIdle()
        assertEquals(0, a.toggles)
        rule.onNodeWithTag(HandsFreeTags.SCREEN).performTouchInput { down(center); advanceEventTime(1_300); up() }
        rule.waitForIdle()
        assertEquals(1, a.toggles)
        rule.onNodeWithTag(HandsFreeTags.EXIT).performClick()
        assertEquals(1, exits)
    }

    @Test fun floorHasDoneAndPauseAsTalkBackActions() {
        val a = Counts()
        show(HANDS_FREE_FLOOR, a)
        val node = rule.onNodeWithTag(HandsFreeTags.SCREEN)
        node.assert(SemanticsMatcher("has custom actions") { it.config.getOrNull(SemanticsActions.CustomActions)?.size == 2 })
        rule.runOnUiThread {
            node.fetchSemanticsNode().config[SemanticsActions.CustomActions].forEach { it.action() }
        }
        assertEquals(1, a.done)
        assertEquals(1, a.toggles)
    }

    @Test fun pocketIgnoresTouchesAndUnlocksWithATwoFingerSwipeUp() {
        val a = Counts()
        var exits = 0
        show(HANDS_FREE_POCKET, a) { exits++ }
        val node = rule.onNodeWithTag(HandsFreeTags.UNLOCK)
        node.performTouchInput { doubleClick(center) }
        node.performTouchInput { down(center); advanceEventTime(1_500); up() }
        node.performTouchInput { swipeUp() }
        rule.waitForIdle()
        assertEquals(0, a.done)
        assertEquals(0, a.toggles)
        assertEquals(0, exits)
        node.performMultiModalInput {
            touch {
                val x1 = width * 0.35f
                val x2 = width * 0.65f
                down(0, Offset(x1, height * 0.9f))
                down(1, Offset(x2, height * 0.9f))
                for (i in 1..10) {
                    val y = height * (0.9f - 0.08f * i)
                    moveTo(0, Offset(x1, y))
                    moveTo(1, Offset(x2, y))
                }
                up(0)
                up(1)
            }
        }
        rule.waitForIdle()
        assertEquals(1, exits)
        assertEquals(0, a.done)
    }

    @Test fun pocketUnlockIsOneTalkBackNode() {
        var exits = 0
        show(HANDS_FREE_POCKET, Counts()) { exits++ }
        rule.onNodeWithTag(HandsFreeTags.UNLOCK).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, exits)
    }

    @Test fun brightnessIsTheWindowsOwnAgainWhenTheScreenCloses() {
        var shown by mutableStateOf(true)
        rule.setContent {
            KinetryTheme(darkTheme = false) {
                if (shown) HandsFreeScreen(state, { t0 }, HANDS_FREE_FLOOR, PlayerActions.None, onPickMode = {}, onExit = {})
            }
        }
        rule.waitForIdle()
        val w = rule.activity.window
        assertEquals(0.01f, w.attributes.screenBrightness, 0.0001f)
        shown = false
        rule.waitForIdle()
        assertEquals(android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE, w.attributes.screenBrightness, 0.0001f)
    }
}
