package app.klabs.kinetry.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import app.klabs.kinetry.ui.screens.ExerciseDetailScreen
import app.klabs.kinetry.ui.screens.LibraryScreen
import app.klabs.kinetry.ui.screens.SettingsScreen
import app.klabs.kinetry.ui.screens.TodayScreen
import app.klabs.kinetry.ui.glyph.LocalFreezeGlyphs
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A few screens in Hindi, to check Devanagari fallback, longer strings and wrapping. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class ScreenshotsTestHindi {
    @get:Rule val rule = createComposeRule()

    @Before fun onlyWhenAsked() {
        assumeTrue(System.getProperty("kt.screens") == "true")
    }

    private fun shot(name: String, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.OFF) {
                androidx.compose.runtime.CompositionLocalProvider(LocalFreezeGlyphs provides true) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(3_000)
        captureScreenRoboImage("build/screens/$name-hindi.png")
    }

    private val repo get() = TestData.repo

    @Test fun today() = shot("05-today") {
        val s = TestData.planned
        val d = TestData.wednesday
        TodayScreen(TodayModel.state(repo, s, d), TodayModel.week(repo, s, d), d, {}, {}, {}, {}, {})
    }

    @Test fun library() = shot("11-library") { LibraryScreen(repo, LibraryQuery(), {}, {}) }

    @Test fun detail() = shot("16-detail-squat") {
        val e = repo.exercise("squat")!!
        ExerciseDetailScreen(e, null, {}, {}, {}, {})
    }

    @Test fun settings() = shot("29-settings") { SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}) }
}
