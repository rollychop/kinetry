package app.klabs.kinetry.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.CustomFoodScreen
import app.klabs.kinetry.diet.ui.MeasureScreen
import app.klabs.kinetry.diet.ui.PlateNameSheet
import app.klabs.kinetry.diet.ui.ProfileScreen
import app.klabs.kinetry.diet.ui.QuickAddScreen
import app.klabs.kinetry.diet.ui.SetupDraft
import app.klabs.kinetry.diet.ui.SetupScreen
import app.klabs.kinetry.diet.ui.SetupStep
import app.klabs.kinetry.diet.ui.TapeSite
import app.klabs.kinetry.diet.ui.TargetsScreen
import app.klabs.kinetry.diet.ui.WeighInScreen
import app.klabs.kinetry.ui.glyph.LocalFreezeGlyphs
import app.klabs.kinetry.ui.screens.LibraryScreen
import app.klabs.kinetry.ui.screens.PlanBuilderScreen
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import app.klabs.kinetry.ui.video.VideoLinkSheet
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Key screens with a field focused and the keyboard up (simulated insets, a stand-in keyboard painted on the
 * picture), light and 1.6× text: the field and the Save bar must show above the keyboard.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ScreenshotsTestIme : ImeShots(Look.LIGHT)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 1.6f)
class ScreenshotsTestImeBig : ImeShots(Look.BIG)

abstract class ImeShots(private val look: Look) {
    @get:Rule val rule = createComposeRule()
    private val f = DietFixtures

    @Before fun onlyWhenAsked() {
        assumeTrue(System.getProperty("kt.screens") == "true")
    }

    private fun shot(name: String, field: Int = 0, last: Boolean = false, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            KinetryTheme(darkTheme = look.dark, reduceMotion = ReduceMotionChoice.OFF) {
                CompositionLocalProvider(LocalFreezeGlyphs provides true) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        val fields = rule.onAllNodes(hasSetTextAction(), useUnmergedTree = true)
        val n = fields.fetchSemanticsNodes().size
        fields[if (last) n - 1 else field].focus()
        rule.mainClock.advanceTimeBy(500)
        Ime.dispatch(rule)
        rule.mainClock.advanceTimeBy(2_000)
        val path = "build/screens/$name-${look.suffix}.png"
        captureScreenRoboImage(path)
        Ime.paintKeyboard(path, rule.density.density)
    }

    @Test fun measureWaist() = shot("ime-01-body-measure-waist") { MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}) }
    @Test fun measureNeck() = shot("ime-02-body-measure-neck", field = 1) { MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}, initialSite = TapeSite.NECK) }
    @Test fun measureScale() = shot("ime-03-body-measure-scale", last = true) { MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}) }
    @Test fun weighIn() = shot("ime-04-body-weigh-in-hidden") { WeighInScreen(f.body(DietSettings(setupState = SetupState.DONE, hideWeight = true)), {}, {}) }
    @Test fun quickAdd() = shot("ime-05-food-quick-add", last = true) { QuickAddScreen(MealSlot.SNACKS, app.klabs.kinetry.core.diet.Diary.DEFAULT_SLOTS, { _, _, _ -> }, {}) }
    @Test fun customFood() = shot("ime-06-food-custom", last = true) { CustomFoodScreen(null, "Masala peanuts", {}, {}) }
    @Test fun setupAbout() = shot("ime-07-food-setup-birth-year") {
        SetupScreen(f.today, true, 406_317, false, {}, {}, initialStep = SetupStep.ABOUT, initial = SetupDraft(birthYear = "1994", noneApply = true))
    }
    @Test fun profile() = shot("ime-08-diet-profile", last = true) { ProfileScreen(f.ui(), true, { _, _ -> }, {}, {}) }
    @Test fun targets() = shot("ime-09-diet-targets-custom", last = true) { TargetsScreen(f.ui(), {}, {}, {}) }
    @Test fun plateName() = shot("ime-10-food-plate-name-sheet") { PlateNameSheet({}, {}) }
    @Test fun videoLink() = shot("ime-11-video-link-sheet") { VideoLinkSheet("Tree pose", null, {}, {}) }
    @Test fun planBuilder() = shot("ime-12-plan-builder-name") { PlanBuilderScreen(null, TestData.repo, 90, {}, {}) }
    @Test fun library() = shot("ime-13-library-search") { AppFrame(Routes.LIBRARY) { LibraryScreen(TestData.repo, LibraryQuery(), {}, {}) } }
}

/** Landscape (keyboard 200dp, as ImeLandscapeTest): the waist field must end above the Save bar (review C2/U2). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-xxhdpi")
class ScreenshotsTestImeLand {
    @get:Rule val rule = createComposeRule()
    private val f = DietFixtures

    @Before fun onlyWhenAsked() {
        assumeTrue(System.getProperty("kt.screens") == "true")
    }

    @Test fun measureWaist() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.OFF) {
                CompositionLocalProvider(LocalFreezeGlyphs provides true) { MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}) }
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        rule.onAllNodes(hasSetTextAction(), useUnmergedTree = true)[0].focus()
        rule.mainClock.advanceTimeBy(500)
        KbEdge.dispatch(rule, 200)
        rule.mainClock.advanceTimeBy(2_000)
        val path = "build/screens/ime-14-body-measure-waist-landscape-light.png"
        captureScreenRoboImage(path)
        Ime.paintKeyboard(path, rule.density.density, keyboardDp = 200)
    }
}
