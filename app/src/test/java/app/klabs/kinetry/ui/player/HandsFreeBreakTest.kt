package app.klabs.kinetry.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.SetAdvance
import app.klabs.kinetry.core.log.WorkKind
import app.klabs.kinetry.data.HANDS_FREE_FLOOR
import app.klabs.kinetry.data.HANDS_FREE_POCKET
import app.klabs.kinetry.ui.theme.KinetryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tester pass on the hands-free screen (wip/guided-tests): single, triple and accidental touches on the floor,
 * partial and one-finger swipes in a pocket, the mode picker, the status lines per phase, Hindi, TalkBack.
 * A known bug is `@Ignore("BUG: …")`; each was run once un-ignored and failed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class HandsFreeBreakTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val t0 = 1_766_000_000_000L
    private val src = PlayerSource("Test")
    private val pushUps = PlayerEntry(1, "push_up", WorkKind.STRENGTH, sets = 3, repsMin = 10, repsMax = 10, restSec = 60, startReps = 10)
    private val pose = PlayerEntry(2, "tree_pose", WorkKind.HOLD, sets = 1, holdSec = 30, restSec = 0, breathe = true)

    private class Counts : PlayerActions by PlayerActions.None {
        var done = 0
        var toggles = 0
        override fun done() { done++ }
        override fun toggleGuide() { toggles++ }
    }

    private fun show(state: PlayerState, mode: String?, actions: Counts = Counts(), now: Long = t0, onPick: (String) -> Unit = {}, onExit: () -> Unit = {}) {
        rule.setContent {
            KinetryTheme(darkTheme = true) {
                HandsFreeScreen(state, { now }, mode, actions, onPickMode = onPick, onExit = onExit, still = true)
            }
        }
        rule.waitForIdle()
    }

    private val askReps = Player.start(src, listOf(pushUps), t0, advance = SetAdvance.ASK)

    // ---- Floor ----

    @Test fun floorSingleTapDoesNothing() {
        val a = Counts()
        show(askReps, HANDS_FREE_FLOOR, a)
        rule.onNodeWithTag(HandsFreeTags.SCREEN).performTouchInput { click(center) }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertEquals(0, a.done)
        assertEquals(0, a.toggles)
    }

    @Test fun floorTripleTapIsOneDone() {
        val a = Counts()
        show(askReps, HANDS_FREE_FLOOR, a)
        rule.onNodeWithTag(HandsFreeTags.SCREEN).performTouchInput {
            click(center); advanceEventTime(120); click(center); advanceEventTime(120); click(center)
        }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertEquals(1, a.done)
        assertEquals(0, a.toggles)
    }

    @Test fun floorTwoTapsFarApartAreNotADoubleTap() {
        val a = Counts()
        show(askReps, HANDS_FREE_FLOOR, a)
        rule.onNodeWithTag(HandsFreeTags.SCREEN).performTouchInput { click(center); advanceEventTime(1_500); click(center) }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertEquals(0, a.done)
    }

    //@Ignore("BUG: on the floor a palm sliding across the screen for 1 s counts as the hold-to-pause (no touch-slop check)")
    @Test fun floorASlidingPalmIsNotAPause() {
        val a = Counts()
        show(askReps, HANDS_FREE_FLOOR, a)
        rule.onNodeWithTag(HandsFreeTags.SCREEN).performTouchInput {
            down(Offset(width * 0.2f, height * 0.5f))
            for (i in 1..13) { advanceEventTime(100); moveTo(Offset(width * (0.2f + 0.05f * i), height * 0.5f)) }
            up()
        }
        rule.waitForIdle()
        assertEquals(0, a.toggles)
    }

    @Test fun floorStatusFollowsThePhase() {
        show(askReps, HANDS_FREE_FLOOR)
        rule.onNodeWithText("Set 1 of 3").assertExists()
        rule.onNodeWithText("Double-tap when done").assertExists()
    }

    @Test fun floorLeadInCountsDownAndSaysHoldToPause() {
        val s = Player.start(src, listOf(pose), t0, advance = SetAdvance.AUTO)
        show(s, HANDS_FREE_FLOOR, now = s.readyAt!! - 2_500)
        rule.onNodeWithText("Starts in 3 s").assertExists()
        rule.onNodeWithText("Hold to pause").assertExists()
    }

    @Test fun floorAskHoldWaitingSaysDoubleTapToStart() {
        val s = Player.start(src, listOf(pose), t0, advance = SetAdvance.ASK)
        show(s, HANDS_FREE_FLOOR)
        rule.onNodeWithText("Double-tap to start").assertExists()
    }

    @Test fun floorHeldSaysHowToResume() {
        show(Player.hold(askReps), HANDS_FREE_FLOOR)
        rule.onNodeWithText("Paused · hold to resume").assertExists()
    }

    @Test fun floorTalkBackNodeReadsTheStatus() {
        show(askReps, HANDS_FREE_FLOOR)
        val desc = rule.onNodeWithTag(HandsFreeTags.SCREEN).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)
        assertTrue("$desc", desc.orEmpty().joinToString().contains("Set 1 of 3"))
    }

    // ---- Pocket ----

    private fun twoFingerSwipe(fromY: Float, toY: Float) {
        rule.onNodeWithTag(HandsFreeTags.UNLOCK).performMultiModalInput {
            touch {
                val x1 = width * 0.35f
                val x2 = width * 0.65f
                down(0, Offset(x1, height * fromY))
                down(1, Offset(x2, height * fromY))
                for (i in 1..10) {
                    val y = height * (fromY + (toY - fromY) * i / 10f)
                    moveTo(0, Offset(x1, y))
                    moveTo(1, Offset(x2, y))
                }
                up(0)
                up(1)
            }
        }
        rule.waitForIdle()
    }

    @Test fun pocketShortOrDownwardTwoFingerSwipesAndOneFingerSwipesDoNotUnlock() {
        val a = Counts()
        var exits = 0
        show(askReps, HANDS_FREE_POCKET, a) { exits++ }
        twoFingerSwipe(0.9f, 0.6f) // 30 % of the screen
        twoFingerSwipe(0.1f, 0.9f) // down
        rule.onNodeWithTag(HandsFreeTags.UNLOCK).performTouchInput { swipeUp(startY = height * 0.98f, endY = height * 0.02f) }
        rule.onNodeWithTag(HandsFreeTags.UNLOCK).performTouchInput { swipeDown() }
        rule.waitForIdle()
        assertEquals(0, exits)
        assertEquals(0, a.done)
        assertEquals(0, a.toggles)
    }

    @Test fun pocketHasNoExitButtonAndNoDoubleTapHint() {
        show(askReps, HANDS_FREE_POCKET)
        rule.onAllNodesWithTag(HandsFreeTags.EXIT).assertCountEquals(0)
        rule.onAllNodesWithText("Double-tap when done").assertCountEquals(0)
        rule.onNodeWithText("Locked · swipe up with two fingers").assertExists()
    }

    @Test fun pocketTalkBackHasOneUnlockAction() {
        var exits = 0
        show(askReps, HANDS_FREE_POCKET) { exits++ }
        val cfg = rule.onNodeWithTag(HandsFreeTags.UNLOCK).fetchSemanticsNode().config
        val actions = cfg.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals(listOf("Unlock"), actions.map { it.label })
        rule.runOnUiThread { actions.single().action() }
        assertEquals(1, exits)
    }

    // ---- The picker ----

    @Test fun thePickerAsksFirstAndRemembersTheAnswer() {
        var picked: String? = null
        var exits = 0
        val a = Counts()
        show(askReps, null, a, onPick = { picked = it }) { exits++ }
        rule.onAllNodesWithTag(HandsFreeTags.SCREEN).assertCountEquals(0)
        rule.onNodeWithText("In a pocket").performClick()
        assertEquals(HANDS_FREE_POCKET, picked)
        rule.onNodeWithText("Not now").performClick()
        assertEquals(1, exits)
        assertEquals("a touch on the picker is never a Done", 0, a.done)
    }

    @Test fun thePickerWithNoAnswerYetHasNoGestureLayer() {
        show(askReps, null)
        rule.onAllNodesWithTag(HandsFreeTags.UNLOCK).assertCountEquals(0)
        assertNull(rule.onAllNodesWithTag(HandsFreeTags.SCREEN).fetchSemanticsNodes().firstOrNull())
    }
}
