package app.klabs.kinetry.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performScrollToIndex
import app.klabs.kinetry.audio.SoundLab
import app.klabs.kinetry.audio.SoundLabScreen
import app.klabs.kinetry.core.cue.BreathPace
import app.klabs.kinetry.core.cue.BreathPins
import app.klabs.kinetry.core.cue.BreathStyle
import app.klabs.kinetry.core.cue.BreathTake
import app.klabs.kinetry.core.cue.BreathVoice
import app.klabs.kinetry.core.log.SetAdvance
import app.klabs.kinetry.ui.glyph.LocalFreezeGlyphs
import app.klabs.kinetry.ui.screens.LicencesScreen
import app.klabs.kinetry.ui.screens.SettingsScreen
import app.klabs.kinetry.ui.screens.SoundSheet
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real breath (real-breath critique B4, B5): the breath sheet, its new rows, the Sound lab, the licences row. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ScreenshotsTestBreath(look: Look) : BreathShots(look) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks(): List<Array<Any>> = listOf(Look.LIGHT, Look.DARK).map { arrayOf<Any>(it) }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 1.6f)
class ScreenshotsTestBreathBig : BreathShots(Look.BIG)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class ScreenshotsTestBreathHindi : BreathShots(Look.LIGHT, suffix = "hindi")

abstract class BreathShots(private val look: Look, private val suffix: String = look.suffix) {
    @get:Rule val rule = createComposeRule()

    @Before fun onlyWhenAsked() {
        assumeTrue(System.getProperty("kt.screens") == "true")
    }

    private fun shot(name: String, before: () -> Any? = {}, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            KinetryTheme(darkTheme = look.dark, reduceMotion = ReduceMotionChoice.OFF) {
                CompositionLocalProvider(LocalFreezeGlyphs provides true) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        before()
        rule.mainClock.advanceTimeBy(1_000)
        captureScreenRoboImage("build/screens/$name-$suffix.png")
    }

    private val settings = TestData.planned.copy(setAdvance = SetAdvance.AUTO, breathStyle = BreathStyle.AUTO)

    // The sheet as a new install sees it: Auto (Real breath) picked, Real breath right under it.
    @Test fun breathSheet() = shot("97-breath-sheet") {
        SettingsScreen(settings, "0.1.14-debug", {}, {}, {}, {}, soundSheetOpen = SoundSheet.BREATH)
    }

    // A custom pace opens the sheet at its end: the steppers, the note, "first minute only" and "Breath on reps" on.
    @Test fun breathSheetEnd() = shot("97b-breath-sheet-end") {
        SettingsScreen(
            settings.copy(breathStyle = BreathStyle.REAL, breathPace = BreathPace(6_000, 10_000).encode(), breathFirstMinute = true, repBreath = true),
            "0.1.14-debug", {}, {}, {}, {}, soundSheetOpen = SoundSheet.BREATH,
        )
    }

    // Settings → Developer (debug builds): the Sound lab row under the update simulator.
    @Test fun developerRows() = shot("97c-breath-developer", before = { rule.onNode(hasScrollAction()).performScrollToIndex(lastSettingsIndex()) }) {
        SettingsScreen(settings, "0.1.14-debug", {}, {}, {}, {}, onUpdateSimulator = {}, onSoundLab = {})
    }

    private fun lastSettingsIndex(): Int {
        // Scroll as far as the list goes: performScrollToIndex needs a real index, so try from the end down.
        for (i in 60 downTo 0) {
            if (runCatching { rule.onNode(hasScrollAction()).performScrollToIndex(i) }.isSuccess) return i
        }
        return 0
    }

    private val lab = BreathPins.TAKES.take(4).map { SoundLab.LabTake(it, "breath/${it.id}.ogg", shipped = true, note = "") } + listOf(
        SoundLab.LabTake(BreathTake("R2-out-00196", BreathTake.Kind.OUT, BreathVoice.DEEPER, 1440, ""), "breath-candidates/R2-out-00196.ogg", false, "mouth exhale (sigh), airy part"),
        SoundLab.LabTake(BreathTake("R3W-in-00158", BreathTake.Kind.IN, BreathVoice.LIGHTER, 1440, ""), "breath-candidates/R3W-in-00158.ogg", false, "Lighter candidate (breathless after a ride)"),
    )

    @Test fun soundLab() = shot("97d-breath-sound-lab") { SoundLabScreen(onBack = {}, takes = lab) }

    // Fix round 1 (UI N1a): a Custom pace with its steppers; the stretch shows whole and middle.
    @Test fun soundLabCustom() = shot("97e-breath-sound-lab-custom") { SoundLabScreen(onBack = {}, pace0 = BreathPace.of(6_000, 10_000), takes = lab) }

    @Test fun licences() = shot("97e-breath-licences", before = { rule.onNode(hasScrollAction()).performScrollToIndex(9) }) {
        LicencesScreen(onBack = {}, onRead = {})
    }
}
