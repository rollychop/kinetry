package app.klabs.kinetry.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.SetAdvance
import app.klabs.kinetry.core.log.WorkKind
import app.klabs.kinetry.data.HANDS_FREE_FLOOR
import app.klabs.kinetry.data.HANDS_FREE_POCKET
import app.klabs.kinetry.ui.theme.KinetryTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The hands-free screen in Hindi: the same lines as English, in the critique's wording (tester pass). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class HandsFreeHindiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val t0 = 1_766_000_000_000L
    private val s = Player.start(
        PlayerSource("Test"),
        listOf(PlayerEntry(1, "push_up", WorkKind.STRENGTH, sets = 3, repsMin = 10, repsMax = 10, restSec = 60, startReps = 10)),
        t0, advance = SetAdvance.ASK,
    )

    private fun show(mode: String) {
        rule.setContent {
            KinetryTheme(darkTheme = true) {
                HandsFreeScreen(s, { t0 }, mode, PlayerActions.None, onPickMode = {}, onExit = {}, still = true)
            }
        }
        rule.waitForIdle()
    }

    @Test fun floorInHindi() {
        show(HANDS_FREE_FLOOR)
        rule.onNodeWithText("सेट 1, कुल 3").assertExists()
        rule.onNodeWithText("हो जाने पर दो बार टैप करें").assertExists()
        rule.onNodeWithText("बाहर").assertExists()
    }

    @Test fun pocketInHindi() {
        show(HANDS_FREE_POCKET)
        rule.onNodeWithText("लॉक है · दो उँगलियों से ऊपर स्वाइप करें").assertExists()
    }
}
