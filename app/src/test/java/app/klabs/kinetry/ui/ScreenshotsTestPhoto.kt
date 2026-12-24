package app.klabs.kinetry.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.VisionScoring
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietSettingsScreen
import app.klabs.kinetry.diet.ui.PhotoActions
import app.klabs.kinetry.diet.ui.PhotoPermissionScreen
import app.klabs.kinetry.diet.ui.PhotoScreen
import app.klabs.kinetry.diet.ui.PhotoSettingsActions
import app.klabs.kinetry.diet.ui.PhotoSettingsScreen
import app.klabs.kinetry.diet.ui.SearchActions
import app.klabs.kinetry.diet.ui.SearchScreen
import app.klabs.kinetry.diet.ui.SearchUi
import app.klabs.kinetry.diet.ui.ServingSheet
import app.klabs.kinetry.diet.ui.DietSettingsActions
import app.klabs.kinetry.diet.vision.PhotoModelUi
import app.klabs.kinetry.diet.vision.PhotoShot
import app.klabs.kinetry.diet.vision.PhotoSuggestion
import app.klabs.kinetry.ui.glyph.LocalFreezeGlyphs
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

/** Photo suggestions (Beta, docs/diet-plan.md §2.7, D4b), light and dark. Own class: own JVM. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ScreenshotsTestPhoto(look: Look) : PhotoShots(look) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks(): List<Array<Any>> = listOf(Look.LIGHT, Look.DARK).map { arrayOf<Any>(it) }
    }
}

/** The same at 1.6× text. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 1.6f)
class ScreenshotsTestPhotoBig : PhotoShots(Look.BIG)

/** In Hindi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class ScreenshotsTestPhotoHindi : PhotoShots(Look.LIGHT, suffix = "hindi")

abstract class PhotoShots(private val look: Look, private val suffix: String = look.suffix) {
    @get:Rule val rule = createComposeRule()

    @Before fun onlyWhenAsked() {
        assumeTrue(System.getProperty("kt.screens") == "true")
    }

    private fun shot(name: String, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            KinetryTheme(darkTheme = look.dark, reduceMotion = ReduceMotionChoice.OFF) {
                CompositionLocalProvider(LocalFreezeGlyphs provides true) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        rule.mainClock.advanceTimeBy(1_000)
        captureScreenRoboImage("build/screens/$name-$suffix.png")
    }

    private val f = DietFixtures
    private val settingsNone = object : PhotoSettingsActions {}
    private val none = object : PhotoActions {}
    /** The sizes of the model this build pins (vision-manifest.json), so the screenshots never show a stale size. */
    private val manifest = java.io.File("../feature/diet/src/main/assets/diet/vision-manifest.json").readText()
    private fun sum(key: String) = Regex("\"$key\": (\\d+)").findAll(manifest).sumOf { it.groupValues[1].toLong() }
    private val available = PhotoModelUi(available = true, downloadBytes = sum("size"))
    private val installed = available.copy(installed = true, installedBytes = sum("unpackedSize"), version = 1)

    @Composable
    private fun FakePreview() = Box(Modifier.fillMaxSize().background(Color(0xFF2B2A27)))

    @Composable
    private fun Photo(shot: PhotoShot, failed: Boolean = false) = KinetryTheme(darkTheme = true, reduceMotion = ReduceMotionChoice.OFF) {
        PhotoScreen(shot, none, preview = { FakePreview() }, cameraFailed = failed)
    }

    private val suggestions = listOf(
        PhotoSuggestion(f.dal, VisionScoring.Match.CLOSE),
        PhotoSuggestion(f.rice, VisionScoring.Match.POSSIBLE),
        PhotoSuggestion(f.chicken, VisionScoring.Match.UNSURE),
    )

    @Test fun settingsOff() = shot("81-food-photo-settings-off") { PhotoSettingsScreen(false, true, available, true, settingsNone) }
    @Test fun settingsDownload() = shot("81b-food-photo-settings-download") { PhotoSettingsScreen(true, true, available, true, settingsNone) }
    @Test fun settingsDownloading() = shot("81c-food-photo-settings-downloading") {
        PhotoSettingsScreen(true, true, available.copy(progress = PackProgress(PackProgress.State.RUNNING, available.downloadBytes!! * 2 / 5, available.downloadBytes!!)), true, settingsNone)
    }
    @Test fun settingsWaitingForWifi() = shot("81c2-food-photo-settings-waiting-for-wifi") {
        PhotoSettingsScreen(true, true, available.copy(progress = PackProgress(PackProgress.State.WAITING), metered = true), true, settingsNone)
    }
    @Test fun settingsPaused() = shot("81c3-food-photo-settings-paused") {
        PhotoSettingsScreen(true, true, available.copy(progress = PackProgress(PackProgress.State.FAILED)), true, settingsNone)
    }
    @Test fun settingsNoFoodData() = shot("81c4-food-photo-settings-no-food-data") { PhotoSettingsScreen(true, true, available, false, settingsNone) }
    @Test fun settingsInstalled() = shot("81d-food-photo-settings-installed") { PhotoSettingsScreen(true, true, installed, true, settingsNone) }
    @Test fun settingsUnavailable() = shot("81e-food-photo-settings-unavailable") { PhotoSettingsScreen(true, true, PhotoModelUi(), false, settingsNone) }
    @Test fun ready() = shot("81f-food-photo-ready") { Photo(PhotoShot(PhotoShot.Phase.READY)) }
    @Test fun looking() = shot("81g-food-photo-looking") { Photo(PhotoShot(PhotoShot.Phase.LOOKING)) }
    @Test fun result() = shot("81h-food-photo-suggestions") { Photo(PhotoShot(PhotoShot.Phase.RESULT, suggestions)) }
    @Test fun notFood() = shot("81i-food-photo-not-food") {
        // Not food caps every row at Unlikely (VisionScoring).
        Photo(PhotoShot(PhotoShot.Phase.RESULT, suggestions.take(2).map { it.copy(match = VisionScoring.Match.UNSURE) }, notFood = true))
    }
    @Test fun failed() = shot("81j-food-photo-failed") { Photo(PhotoShot(PhotoShot.Phase.FAILED)) }
    @Test fun noCamera() = shot("81k-food-photo-camera-failed") { Photo(PhotoShot(PhotoShot.Phase.READY), failed = true) }
    @Test fun permission() = shot("81l-food-photo-permission") { PhotoPermissionScreen(denied = false, settingsOnly = false, {}, {}, {}) }
    @Test fun permissionDenied() = shot("81l2-food-photo-permission-denied") { PhotoPermissionScreen(denied = true, settingsOnly = true, {}, {}, {}) }
    @Test fun picked() = shot("81m-food-photo-serving-sheet") {
        Photo(PhotoShot(PhotoShot.Phase.RESULT, suggestions))
        KinetryTheme(darkTheme = true, reduceMotion = ReduceMotionChoice.OFF) {
            ServingSheet(f.dal, f.dal.defaultServing(), MealSlot.LUNCH, app.klabs.kinetry.core.diet.Diary.DEFAULT_SLOTS, true, { _, _ -> }, {})
        }
    }
    @Test fun searchBar() = shot("81n-food-search-photo-icon") {
        SearchScreen(SearchUi(slot = MealSlot.LUNCH), true, 406_317, true, object : SearchActions {}, photo = true)
    }
    @Test fun dietSettingsRow() = shot("81o-diet-settings-photo-row") {
        DietSettingsScreen(f.ui(settings = DietSettings(setupState = SetupState.DONE, photoBeta = true)), object : DietSettingsActions {}, initialFirstItem = 11, photoReady = true)
    }
}
