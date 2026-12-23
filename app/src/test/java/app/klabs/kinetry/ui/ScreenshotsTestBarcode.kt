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
import app.klabs.kinetry.diet.data.BarcodeLookup
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.diet.data.pack.Product
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.BarcodeActions
import app.klabs.kinetry.diet.ui.BarcodePermissionScreen
import app.klabs.kinetry.diet.ui.BarcodeScreen
import app.klabs.kinetry.diet.ui.BarcodeUi
import app.klabs.kinetry.diet.ui.CustomFoodScreen
import app.klabs.kinetry.diet.ui.FoodActions
import app.klabs.kinetry.diet.ui.PackUi
import app.klabs.kinetry.diet.ui.PacksScreen
import app.klabs.kinetry.diet.ui.SearchActions
import app.klabs.kinetry.diet.ui.SearchScreen
import app.klabs.kinetry.diet.ui.SearchUi
import app.klabs.kinetry.diet.ui.ServingSheet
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

/** The barcode scan (docs/diet-plan.md §2.6, D4) and the screens it touches, light and dark. Own class: own JVM. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ScreenshotsTestBarcode(look: Look) : BarcodeShots(look) {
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
class ScreenshotsTestBarcodeBig : BarcodeShots(Look.BIG)

/** In Hindi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class ScreenshotsTestBarcodeHindi : BarcodeShots(Look.LIGHT, suffix = "hindi")

abstract class BarcodeShots(private val look: Look, private val suffix: String = look.suffix) {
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
    private val none = object : BarcodeActions {}
    private val packIn = PackUi(installed = true, downloadBytes = 519_342, installedBytes = 1_298_432, version = 2)
    private val packOut = PackUi(installed = false, downloadBytes = 519_342)

    /** The camera picture stands in as a dim, slightly warm field (no photo in tests). */
    @Composable
    private fun FakePreview() = Box(Modifier.fillMaxSize().background(Color(0xFF2B2A27)))

    /** The camera screen is always dark, as the route draws it. */
    @Composable
    private fun Scan(ui: BarcodeUi, typing: Boolean = false, typed: String = "") =
        KinetryTheme(darkTheme = true, reduceMotion = ReduceMotionChoice.OFF) {
            BarcodeScreen(ui, none, preview = { FakePreview() }, initialTyping = typing, initialTyped = typed)
        }

    private val product = FoodChoice.fromProduct(
        Product("8901058000290", "Glucose biscuits", "Parle", "250 g", 452.0, 7.0, 77.0, 13.0, 1.5, 25.0, 300.0, 25.0, "VEG", 1), 2,
    )

    @Test fun scan() = shot("80-food-barcode-scan") { Scan(BarcodeUi(pack = packIn, hasTorch = true)) }
    @Test fun scanNoPack() = shot("80b-food-barcode-no-data") { Scan(BarcodeUi(pack = packOut, hasTorch = true)) }
    @Test fun scanDownloading() = shot("80c-food-barcode-downloading") {
        Scan(BarcodeUi(pack = packOut.copy(progress = PackProgress(PackProgress.State.RUNNING, 210_000, 519_342)), hasTorch = true))
    }
    @Test fun notFound() = shot("80d-food-barcode-not-found") { Scan(BarcodeUi(pack = packIn, hasTorch = true, notFound = BarcodeLookup.NotFound("8901234567890", true))) }
    @Test fun notFoundNoPack() = shot("80e-food-barcode-not-found-no-data") {
        Scan(BarcodeUi(pack = packOut, hasTorch = true, notFound = BarcodeLookup.NotFound("8901234567890", false)))
    }
    @Test fun typing() = shot("80f-food-barcode-type") { Scan(BarcodeUi(pack = packIn, hasTorch = true), typing = true) }
    @Test fun typingError() = shot("80g-food-barcode-type-error") { Scan(BarcodeUi(pack = packIn, hasTorch = true), typing = true, typed = "8901058000291") }
    @Test fun noCamera() = shot("80h-food-barcode-camera-failed") { Scan(BarcodeUi(pack = packIn, cameraFailed = true)) }
    @Test fun permission() = shot("80i-food-barcode-permission") { BarcodePermissionScreen(denied = false, settingsOnly = false, {}, {}, {}) }
    @Test fun permissionDenied() = shot("80j-food-barcode-permission-denied") { BarcodePermissionScreen(denied = true, settingsOnly = true, {}, {}, {}) }
    @Test fun found() = shot("80k-food-barcode-found-sheet") {
        Scan(BarcodeUi(pack = packIn))
        KinetryTheme(darkTheme = true, reduceMotion = ReduceMotionChoice.OFF) {
            ServingSheet(product, product.defaultServing(), MealSlot.SNACKS, app.klabs.kinetry.core.diet.Diary.DEFAULT_SLOTS, true, { _, _ -> }, {})
        }
    }
    @Test fun foundHideCalories() = shot("80l-food-barcode-found-hide-calories") {
        Scan(BarcodeUi(pack = packIn))
        KinetryTheme(darkTheme = true, reduceMotion = ReduceMotionChoice.OFF) {
            ServingSheet(product, product.defaultServing(), MealSlot.SNACKS, app.klabs.kinetry.core.diet.Diary.DEFAULT_SLOTS, false, { _, _ -> }, {}, showNutrients = true)
        }
    }
    @Test fun customWithBarcode() = shot("80m-food-custom-barcode") { CustomFoodScreen(null, "", {}, {}, initialBarcode = "8901234567890") }
    @Test fun customBarcodeOnAnotherFood() = shot("80q-food-custom-barcode-moves") {
        CustomFoodScreen(null, "", {}, {}, initialBarcode = "8901234567890", barcodeOwner = { "Glucose biscuits" })
    }
    @Test fun notFoundWaitingForWifi() = shot("80r-food-barcode-not-found-waiting") {
        Scan(BarcodeUi(pack = packOut.copy(metered = true, progress = PackProgress(PackProgress.State.WAITING, 0, 519_342)), hasTorch = true, notFound = BarcodeLookup.NotFound("8901234567890", false)))
    }
    @Test fun searchBar() = shot("80n-food-search-barcode-icon") { SearchScreen(SearchUi(slot = MealSlot.SNACKS), true, 406_317, true, object : SearchActions {}) }
    @Test fun downloads() = shot("80o-diet-downloads-barcode") {
        PacksScreen(f.ui().copy(barcodePack = packIn), true, {}, object : FoodActions {}, {}, {})
    }
    @Test fun downloadsNoBarcode() = shot("80p-diet-downloads-no-barcode") {
        PacksScreen(f.ui(settings = DietSettings(setupState = SetupState.DONE)).copy(barcodePack = packOut), true, {}, object : FoodActions {}, {}, {})
    }
}
