package app.klabs.kinetry.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import app.klabs.kinetry.diet.DietRoutes
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.FoodActions
import app.klabs.kinetry.diet.ui.FoodScreen
import app.klabs.kinetry.diet.ui.FoodTab
import app.klabs.kinetry.diet.ui.TargetsScreen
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

/** The Body tab (docs/diet-plan.md §2.8, D3) and its screens, light and dark. Its own class: one JVM per class. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ScreenshotsTestBody(look: Look) : BodyShots(look) {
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
class ScreenshotsTestBodyBig : BodyShots(Look.BIG)

/** Key Body screens in Hindi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class ScreenshotsTestBodyHindi : BodyShots(Look.LIGHT, suffix = "hindi", only = BodyShots.HINDI)

abstract class BodyShots(private val look: Look, private val suffix: String = look.suffix, private val only: Set<String>? = null) {
    @get:Rule val rule = createComposeRule()

    @Before fun onlyWhenAsked() {
        assumeTrue(System.getProperty("kt.screens") == "true")
    }

    private fun shot(name: String, before: () -> Any? = {}, content: @Composable () -> Unit) {
        assumeTrue(only == null || name in only)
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

    private val f = DietFixtures
    private val none = object : FoodActions {}

    @Composable
    private fun Food(ui: app.klabs.kinetry.diet.ui.DietUi) = AppFrame(DietRoutes.FOOD) { FoodScreen(ui, none) }

    // Body (§2.8)
    @Composable
    private fun Body(ui: app.klabs.kinetry.diet.ui.DietUi, sheet: app.klabs.kinetry.diet.ui.MethodSheet? = null, range: app.klabs.kinetry.diet.ui.TrendRange = app.klabs.kinetry.diet.ui.TrendRange.W4) =
        AppFrame(DietRoutes.FOOD) { FoodScreen(ui, none, initialTab = FoodTab.BODY, bodySheet = sheet, trendRange = range) }

    private fun scrollToText(t: String): () -> Unit = {
        // A plain scrolling column only moves on a frame: let the clock run for the scroll, then hold it again.
        rule.mainClock.autoAdvance = true
        rule.onNode(hasScrollAction()).performScrollToNode(hasText(t, substring = true))
        rule.mainClock.autoAdvance = false
    }

    /** The Body tab's list, by item key (a node already on screen wouldn't scroll by text). */
    private fun toKey(k: String): () -> Unit = { rule.onNode(hasScrollAction()).performScrollToKey(k) }

    @Test fun body() = shot("65-food-body") { Body(f.body()) }
    @Test fun bodyInsight() = shot("65c-food-body-insight", before = toKey("insight")) { Body(f.body()) }
    @Test fun bodyTrend() = shot("65d-food-body-trend", before = toKey("trend")) { Body(f.body(DietSettings(setupState = SetupState.DONE, akaShown = true))) }
    @Test fun bodyTrend3m() = shot("65e-food-body-trend-3m", before = toKey("trend")) {
        Body(f.body(DietSettings(setupState = SetupState.DONE, akaShown = true)), range = app.klabs.kinetry.diet.ui.TrendRange.M3)
    }
    @Test fun bodyLower() = shot("65f-food-body-measurements", before = toKey("measurements")) { Body(f.body(DietSettings(setupState = SetupState.DONE, akaShown = true))) }
    @Test fun bodyEmpty() = shot("65g-food-body-empty") { Body(f.ui()) }
    @Test fun bodyEmptyLower() = shot("65h-food-body-empty-trend", before = toKey("trend")) { Body(f.ui(weighIns = f.weighIns.takeLast(1))) }
    @Test fun bodyHideWeight() = shot("65i-food-body-hide-weight") { Body(f.body(DietSettings(setupState = SetupState.DONE, hideWeight = true, akaShown = true))) }
    @Test fun bodyHideWeightLower() = shot("65j-food-body-hide-weight-trend", before = toKey("trend")) {
        Body(f.body(DietSettings(setupState = SetupState.DONE, hideWeight = true, hideBodyFat = true, akaShown = true)))
    }
    @Test fun bodyFlags() = shot("65k-food-body-flags") {
        Body(f.body(DietSettings(setupState = SetupState.DONE, akaShown = true), flags = listOf(app.klabs.kinetry.core.diet.FlagKind.FAST_LOSS)))
    }
    @Test fun bodySheet() = shot("65l-food-body-method-sheet") { Body(f.body(DietSettings(setupState = SetupState.DONE, akaShown = true)), sheet = app.klabs.kinetry.diet.ui.MethodSheet.BODY_FAT) }
    @Test fun logFlag() = shot("64l-food-log-flag") { Food(f.ui(flags = listOf(app.klabs.kinetry.core.diet.FlagKind.LOW_INTAKE))) }
    @Test fun weighIn() = shot("77-body-weigh-in") { app.klabs.kinetry.diet.ui.WeighInScreen(f.body(), {}, {}) }
    @Test fun weighInHidden() = shot("77b-body-weigh-in-hidden") { app.klabs.kinetry.diet.ui.WeighInScreen(f.body(DietSettings(setupState = SetupState.DONE, hideWeight = true)), {}, {}) }
    @Test fun weighInSaved() = shot("77c-body-weigh-in-saved") { app.klabs.kinetry.diet.ui.WeighInScreen(f.body(DietSettings(setupState = SetupState.DONE, hideWeight = true)), {}, {}, initiallySaved = true) }
    @Test fun measure() = shot("78-body-measure") { app.klabs.kinetry.diet.ui.MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}) }
    @Test fun measureNeck() = shot("78b-body-measure-neck") { app.klabs.kinetry.diet.ui.MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}, initialSite = app.klabs.kinetry.diet.ui.TapeSite.NECK) }
    @Test fun measureHip() = shot("78c-body-measure-hip") {
        app.klabs.kinetry.diet.ui.MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}, initialSite = app.klabs.kinetry.diet.ui.TapeSite.HIP, scroll = androidx.compose.foundation.ScrollState(1_000))
    }
    @Test fun weightsTable() = shot("79-body-weights-table") { app.klabs.kinetry.diet.ui.WeightTableScreen(f.body(), {}, {}) }
    @Test fun targetsAdaptive() = shot("71d-diet-targets-adaptive") {
        val b = f.body()
        val prior = app.klabs.kinetry.core.diet.TargetMath.compute(b.input!!).tdeePrior
        TargetsScreen(
            f.ui(
                profile = f.profile.copy(bfForBmr = true), weighIns = f.weighIns, measurements = f.measurements,
                snapshot = app.klabs.kinetry.diet.data.user.TargetSnapshot(f.today.toEpochDay() - 2, prior, prior - 260, 0.75, prior - 150, 0, 0, 0, 0, false, "ADAPTIVE"),
            ),
            {}, {}, {}, scroll = androidx.compose.foundation.ScrollState(1_000),
        )
    }
    @Test fun targetsLearning() = shot("71e-diet-targets-learning") {
        TargetsScreen(f.ui(weighIns = f.weighIns, adaptive = app.klabs.kinetry.diet.ui.AdaptiveStatus(9, 7, false)), {}, {}, {})
    }
    @Test fun targetsHideWeight() = shot("71f-diet-targets-hide-weight") {
        TargetsScreen(f.ui(settings = DietSettings(setupState = SetupState.DONE, hideWeight = true), weighIns = f.weighIns), {}, {}, {})
    }

    // ---- D3 fix round 1: states the critique couldn't judge ----
    private val done = DietSettings(setupState = SetupState.DONE, akaShown = true)
    private val day = f.today.toEpochDay()
    private val oldWeighIns get() = f.weighIns.filter { it.epochDay < day - 20 }

    @Test fun bodyNoTargetsCondition() = shot("65m-food-body-no-targets-condition") {
        Body(f.body(done).copy(safety = app.klabs.kinetry.core.diet.NoTargetsReason.HEALTH_CONDITION))
    }
    @Test fun bodyTrendPaused() = shot("65n-food-body-trend-paused", before = toKey("trend")) { Body(f.ui(settings = done, weighIns = oldWeighIns, measurements = f.measurements)) }
    @Test fun bodyTrendPausedHidden() = shot("65o-food-body-trend-paused-hide-weight", before = toKey("trend")) {
        Body(f.ui(settings = done.copy(hideWeight = true), weighIns = oldWeighIns, measurements = f.measurements))
    }
    @Test fun bodyHideBodyFatInsight() = shot("65p-food-body-hide-body-fat-insight", before = toKey("insight")) { Body(f.body(done.copy(hideBodyFat = true))) }
    @Test fun bodyScaleValue() = shot("65q-food-body-scale-value") {
        Body(f.ui(settings = done, weighIns = f.weighIns, measurements = f.measurements + app.klabs.kinetry.diet.data.user.Measurement(3, day - 1, deviceBfPct = 18.0, deviceLabel = "Smart scale", createdAt = 0)))
    }
    @Test fun bodyLowBodyFat() = shot("65r-food-body-low-body-fat") {
        Body(f.ui(settings = done, weighIns = f.weighIns, measurements = f.measurements + app.klabs.kinetry.diet.data.user.Measurement(3, day - 1, deviceBfPct = 5.0, createdAt = 0)))
    }
    @Test fun bodyRemeasure() = shot("65s-food-body-remeasure") {
        Body(f.ui(settings = done, weighIns = f.weighIns, measurements = listOf(app.klabs.kinetry.diet.data.user.Measurement(1, day - 1, waistCm = 55.0, createdAt = 0))))
    }
    @Test fun bodyMoreFlags() = shot("65t-food-body-more-flags") {
        Body(f.body(done, flags = listOf(app.klabs.kinetry.core.diet.FlagKind.GOAL_SWITCHED, app.klabs.kinetry.core.diet.FlagKind.LOW_INTAKE, app.klabs.kinetry.core.diet.FlagKind.BELOW_FLOOR_EDITS)))
    }
    @Test fun bodyPounds() = shot("65u-food-body-trend-lb", before = toKey("trend")) { Body(f.body(done).copy(pounds = true)) }
    @Test fun bodyInches() = shot("65v-food-body-measurements-in", before = toKey("measurements")) {
        Body(f.body(done.copy(lengthUnit = app.klabs.kinetry.diet.settings.LengthUnit.IN)).copy(pounds = true))
    }
    @Test fun bodyHideWeightNoWaist() = shot("65w-food-body-hide-weight-no-waist") { Body(f.ui(settings = done.copy(hideWeight = true), weighIns = f.weighIns)) }
    @Test fun bodyHideTrendToo() = shot("65x-food-body-hide-weight-and-trend", before = toKey("trend")) {
        Body(f.body(done.copy(hideWeight = true, hideTrendWords = true)))
    }
    @Test fun bodyOldReadings() = shot("65y-food-body-old-readings") {
        Body(f.ui(settings = done, weighIns = f.weighIns, measurements = listOf(app.klabs.kinetry.diet.data.user.Measurement(1, day - 120, waistCm = 89.5, neckCm = 37.5, createdAt = 0))))
    }
    @Test fun bodyStaleNeck() = shot("65z-food-body-stale-neck") {
        Body(f.ui(settings = done, weighIns = f.weighIns, measurements = listOf(
            app.klabs.kinetry.diet.data.user.Measurement(1, day - 200, neckCm = 37.5, createdAt = 0),
            app.klabs.kinetry.diet.data.user.Measurement(2, day - 2, waistCm = 88.0, createdAt = 0),
        )))
    }
    @Test fun weighInOutlier() = shot("77d-body-weigh-in-outlier") {
        app.klabs.kinetry.diet.ui.WeighInScreen(f.body(DietSettings(setupState = SetupState.DONE, hideWeight = true)), {}, {}, initiallyAsking = true)
    }

    companion object {
        val HINDI = setOf("65-food-body", "65c-food-body-insight", "77-body-weigh-in", "78-body-measure", "71e-diet-targets-learning", "65m-food-body-no-targets-condition")
    }
}
