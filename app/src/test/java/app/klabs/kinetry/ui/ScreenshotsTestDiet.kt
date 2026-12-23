package app.klabs.kinetry.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.NoTargetsReason
import app.klabs.kinetry.diet.DietRoutes
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.CustomFoodScreen
import app.klabs.kinetry.diet.ui.DietSettingsActions
import app.klabs.kinetry.diet.ui.DietSettingsScreen
import app.klabs.kinetry.diet.ui.FoodActions
import app.klabs.kinetry.diet.ui.FoodScreen
import app.klabs.kinetry.diet.ui.FoodTab
import app.klabs.kinetry.diet.ui.FoodTodayCard
import app.klabs.kinetry.diet.ui.PacksScreen
import app.klabs.kinetry.diet.ui.ProfileScreen
import app.klabs.kinetry.diet.ui.QuickAddScreen
import app.klabs.kinetry.diet.ui.SearchActions
import app.klabs.kinetry.diet.ui.SearchScreen
import app.klabs.kinetry.diet.ui.SearchUi
import app.klabs.kinetry.diet.ui.ServingSheet
import app.klabs.kinetry.diet.ui.SetupDraft
import app.klabs.kinetry.diet.ui.SetupScreen
import app.klabs.kinetry.diet.ui.SetupStep
import app.klabs.kinetry.diet.ui.SupportScreen
import app.klabs.kinetry.diet.ui.TargetsScreen
import app.klabs.kinetry.ui.glyph.LocalFreezeGlyphs
import app.klabs.kinetry.ui.screens.TodayScreen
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

/** The diet screens (docs/diet-plan.md D2) and each of their states, light and dark. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ScreenshotsTestDiet(look: Look) : DietShots(look) {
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
class ScreenshotsTestDietBig : DietShots(Look.BIG)

/** Key diet screens in Hindi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class ScreenshotsTestDietHindi : DietShots(Look.LIGHT, suffix = "hindi", only = DietShots.HINDI)

abstract class DietShots(private val look: Look, private val suffix: String = look.suffix, private val only: Set<String>? = null) {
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
    private val noSearch = object : SearchActions {}
    private fun scrollTo(i: Int): () -> Unit = { rule.onNode(hasScrollAction()).performScrollToIndex(i) }

    @Composable
    private fun Food(ui: app.klabs.kinetry.diet.ui.DietUi, tab: FoodTab = FoodTab.LOG, plate: MealSlot? = null) = AppFrame(DietRoutes.FOOD) {
        FoodScreen(ui, none, initialTab = tab, plateSheetFor = plate)
    }

    @Composable
    private fun Setup(step: SetupStep, draft: SetupDraft = SetupDraft(), diary: Boolean = false) =
        SetupScreen(f.today, true, 406_317, false, {}, {}, initialStep = step, initial = draft, initialDiaryOnly = diary)

    // Setup (§2.1)
    @Test fun setupIntro() = shot("60-food-setup-intro") { AppFrame(DietRoutes.FOOD) { Setup(SetupStep.INTRO) } }
    @Test fun setupAbout() = shot("61-food-setup-about") { Setup(SetupStep.ABOUT, SetupDraft(birthYear = "1994", noneApply = true)) }
    @Test fun setupAbout18() = shot("61b-food-setup-about-18") { Setup(SetupStep.ABOUT, SetupDraft(birthYear = "2008")) }
    @Test fun setupDiary() = shot("61c-food-setup-diary") { Setup(SetupStep.ABOUT, SetupDraft(birthYear = "1994", noneApply = true), diary = true) }
    @Test fun setupBody() = shot("62-food-setup-body") { Setup(SetupStep.BODY, SetupDraft(birthYear = "1994", heightCm = 172, weightKg = 71.0)) }
    @Test fun setupGoal() = shot("63-food-setup-goal") { Setup(SetupStep.GOAL, SetupDraft(birthYear = "1994", goal = app.klabs.kinetry.core.diet.Goal.LOSE)) }
    @Test fun setupNoWeight() = shot("63c-food-setup-goal-no-weight") { Setup(SetupStep.GOAL, SetupDraft(birthYear = "1994", skipWeight = true)) }
    @Test fun setupMinor() = shot("63d-food-setup-under-18") { Setup(SetupStep.MINOR, SetupDraft(birthYear = "2011")) }

    // Log (§2.2)
    @Test fun log() = shot("64-food-log") { Food(f.ui()) }
    @Test fun logLower() = shot("64b-food-log-slots", before = scrollTo(2)) { Food(f.ui()) }
    @Test fun logDay() = shot("64c-food-log-day-status", before = scrollTo(5)) { Food(f.ui(pack = f.notInstalled)) }
    @Test fun logEmpty() = shot("64d-food-log-empty-no-pack") { Food(f.ui(entries = emptyList(), pack = f.notInstalled, water = 0)) }
    @Test fun logDownloading() = shot("64e-food-log-downloading", before = scrollTo(6)) { Food(f.ui(entries = emptyList(), pack = f.downloading)) }
    @Test fun logHideCalories() = shot("64f-food-log-hide-calories") { Food(f.ui(settings = DietSettings(setupState = SetupState.DONE, hideCalories = true))) }
    @Test fun logJustTrack() = shot("64g-food-log-just-track") { Food(f.ui(settings = DietSettings(setupState = SetupState.DIARY, justTrack = true))) }
    @Test fun logMinor() = shot("64h-food-log-under-18") { Food(f.ui(settings = DietSettings(setupState = SetupState.DIARY), profile = f.profile.copy(birthYear = 2011), weight = null)) }
    @Test fun logAbove() = shot("64i-food-log-above-target") {
        Food(f.ui(entries = f.entries + f.entries.map { it.copy(id = it.id + 10, uid = it.uid + "b", slot = "DINNER") } + f.entries.take(2).map { it.copy(id = it.id + 20, uid = it.uid + "c", slot = "SNACKS") }))
    }
    @Test fun logRestored() = shot("64j-food-log-restored") { Food(f.ui(safety = null)) }
    @Test fun logPlateSheet() = shot("64k-food-save-plate") { Food(f.ui(), plate = MealSlot.LUNCH) }

    // Body (§2.8)
    @Composable
    private fun Body(ui: app.klabs.kinetry.diet.ui.DietUi, sheet: app.klabs.kinetry.diet.ui.MethodSheet? = null, range: app.klabs.kinetry.diet.ui.TrendRange = app.klabs.kinetry.diet.ui.TrendRange.W4) =
        AppFrame(DietRoutes.FOOD) { FoodScreen(ui, none, initialTab = FoodTab.BODY, bodySheet = sheet, trendRange = range) }

    private fun scrollToText(t: String): () -> Unit = { rule.onNode(hasScrollAction()).performScrollToNode(hasText(t, substring = true)) }

    @Test fun body() = shot("65-food-body") { Body(f.body()) }
    @Test fun bodyInsight() = shot("65c-food-body-insight", before = scrollToText("typical weight (estimate)")) { Body(f.body()) }
    @Test fun bodyTrend() = shot("65d-food-body-trend", before = scrollToText("smooths out")) { Body(f.body(DietSettings(setupState = SetupState.DONE, akaShown = true))) }
    @Test fun bodyTrend3m() = shot("65e-food-body-trend-3m", before = scrollToText("smooths out")) {
        Body(f.body(DietSettings(setupState = SetupState.DONE, akaShown = true)), range = app.klabs.kinetry.diet.ui.TrendRange.M3)
    }
    @Test fun bodyLower() = shot("65f-food-body-measurements", before = scrollToText("Profile")) { Body(f.body(DietSettings(setupState = SetupState.DONE, akaShown = true))) }
    @Test fun bodyEmpty() = shot("65g-food-body-empty") { Body(f.ui()) }
    @Test fun bodyEmptyLower() = shot("65h-food-body-empty-trend", before = scrollToText("two weigh-ins")) { Body(f.ui(weighIns = f.weighIns.takeLast(1))) }
    @Test fun bodyHideWeight() = shot("65i-food-body-hide-weight") { Body(f.body(DietSettings(setupState = SetupState.DONE, hideWeight = true, akaShown = true))) }
    @Test fun bodyHideWeightLower() = shot("65j-food-body-hide-weight-trend", before = scrollToText("Add weigh-in")) {
        Body(f.body(DietSettings(setupState = SetupState.DONE, hideWeight = true, hideBodyFat = true, akaShown = true)))
    }
    @Test fun bodyFlags() = shot("65k-food-body-flags") {
        Body(f.body(DietSettings(setupState = SetupState.DONE, akaShown = true), flags = listOf(app.klabs.kinetry.core.diet.FlagKind.GOAL_SWITCHED, app.klabs.kinetry.core.diet.FlagKind.FAST_LOSS)))
    }
    @Test fun bodySheet() = shot("65l-food-body-method-sheet") { Body(f.body(DietSettings(setupState = SetupState.DONE, akaShown = true)), sheet = app.klabs.kinetry.diet.ui.MethodSheet.BODY_FAT) }
    @Test fun logFlag() = shot("64l-food-log-flag") { Food(f.ui(flags = listOf(app.klabs.kinetry.core.diet.FlagKind.LOW_INTAKE))) }
    @Test fun weighIn() = shot("77-body-weigh-in") { app.klabs.kinetry.diet.ui.WeighInScreen(f.body(), {}, {}) }
    @Test fun weighInHidden() = shot("77b-body-weigh-in-hidden") { app.klabs.kinetry.diet.ui.WeighInScreen(f.body(DietSettings(setupState = SetupState.DONE, hideWeight = true)), {}, {}) }
    @Test fun weighInSaved() = shot("77c-body-weigh-in-saved") { app.klabs.kinetry.diet.ui.WeighInScreen(f.body(DietSettings(setupState = SetupState.DONE, hideWeight = true)), {}, {}, initiallySaved = true) }
    @Test fun measure() = shot("78-body-measure") { app.klabs.kinetry.diet.ui.MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}) }
    @Test fun measureNeck() = shot("78b-body-measure-neck") { app.klabs.kinetry.diet.ui.MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}, initialSite = app.klabs.kinetry.diet.ui.TapeSite.NECK) }
    @Test fun measureHip() = shot("78c-body-measure-hip", before = scrollToText("scale or scan")) {
        app.klabs.kinetry.diet.ui.MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}, initialSite = app.klabs.kinetry.diet.ui.TapeSite.HIP)
    }
    @Test fun weightsTable() = shot("79-body-weights-table") { app.klabs.kinetry.diet.ui.WeightTableScreen(f.body(), {}, {}) }
    @Test fun targetsAdaptive() = shot("71d-diet-targets-adaptive", before = scrollToText("body fat estimate")) {
        val b = f.body()
        val prior = app.klabs.kinetry.core.diet.TargetMath.compute(b.input!!).tdeePrior
        TargetsScreen(
            f.ui(
                profile = f.profile.copy(bfForBmr = true), weighIns = f.weighIns, measurements = f.measurements,
                snapshot = app.klabs.kinetry.diet.data.user.TargetSnapshot(f.today.toEpochDay() - 2, prior, prior - 260, 0.75, prior - 150, 0, 0, 0, 0, false, "ADAPTIVE"),
            ),
            {}, {}, {},
        )
    }
    @Test fun targetsLearning() = shot("71e-diet-targets-learning") {
        TargetsScreen(f.ui(weighIns = f.weighIns, adaptive = app.klabs.kinetry.diet.ui.AdaptiveStatus(9, 7, false)), {}, {}, {})
    }
    @Test fun targetsHideWeight() = shot("71f-diet-targets-hide-weight") {
        TargetsScreen(f.ui(settings = DietSettings(setupState = SetupState.DONE, hideWeight = true), weighIns = f.weighIns), {}, {}, {})
    }
    @Test fun bodyNoTargets() = shot("65b-food-body-no-targets") { Food(f.ui(safety = NoTargetsReason.PREGNANCY_OR_BREASTFEEDING, profile = f.profile.copy(sexForEstimate = "F")), FoodTab.BODY) }

    // Search (§2.3, §2.11)
    @Test fun search() = shot("66-food-search") { SearchScreen(f.searchResults, true, 406_317, true, noSearch) }
    @Test fun searchRecent() = shot("66b-food-search-recent") { SearchScreen(f.searchRecent, true, 406_317, true, noSearch) }
    @Test fun searchRecentEmpty() = shot("66c-food-search-recent-empty") { SearchScreen(SearchUi(slot = MealSlot.LUNCH), true, 406_317, true, noSearch) }
    @Test fun searchNoPack() = shot("66d-food-search-no-pack") { SearchScreen(SearchUi(slot = MealSlot.LUNCH), false, 406_317, true, noSearch) }
    @Test fun searchNoMatch() = shot("66e-food-search-no-match") { SearchScreen(SearchUi(query = "xyz", searched = true, slot = MealSlot.LUNCH), true, 406_317, true, noSearch) }
    @Test fun searchFavouritesEmpty() = shot("66f-food-search-favourites-empty") { SearchScreen(SearchUi(tab = app.klabs.kinetry.diet.ui.SearchTab.FAVOURITES), true, 406_317, true, noSearch) }
    @Test fun searchMineEmpty() = shot("66g-food-search-mine-empty") { SearchScreen(SearchUi(tab = app.klabs.kinetry.diet.ui.SearchTab.MINE), true, 406_317, true, noSearch) }
    @Test fun searchMine() = shot("66h-food-search-mine") { SearchScreen(f.searchMine, true, 406_317, true, noSearch) }

    // Serving sheet (§2.4)
    @Test fun sheetDal() = shot("67-food-serving-dal") {
        SearchScreen(f.searchResults, true, 406_317, true, noSearch)
        ServingSheet(f.dal, f.dal.defaultServing(), MealSlot.LUNCH, app.klabs.kinetry.core.diet.Diary.DEFAULT_SLOTS, true, { _, _ -> }, {})
    }
    @Test fun sheetRoti() = shot("67b-food-serving-roti") {
        SearchScreen(f.searchRecent, true, 406_317, true, noSearch)
        ServingSheet(f.roti, f.roti.defaultServing().copy(count = 2.0), MealSlot.LUNCH, app.klabs.kinetry.core.diet.Diary.DEFAULT_SLOTS, true, { _, _ -> }, {})
    }
    @Test fun sheetEdit() = shot("67c-food-serving-edit") {
        Food(f.ui())
        val e = f.entries[2]
        ServingSheet(app.klabs.kinetry.diet.data.FoodChoice.fromEntry(e), app.klabs.kinetry.diet.data.Serving("katori", 1.0), MealSlot.LUNCH, app.klabs.kinetry.core.diet.Diary.DEFAULT_SLOTS, true, { _, _ -> }, {}, onDelete = {})
    }

    // Quick add and custom foods (§2.5)
    @Test fun quickAdd() = shot("68-food-quick-add") { QuickAddScreen(MealSlot.SNACKS, app.klabs.kinetry.core.diet.Diary.DEFAULT_SLOTS, { _, _, _ -> }, {}) }
    @Test fun custom() = shot("69-food-custom") { CustomFoodScreen(null, "Masala peanuts", {}, {}) }
    @Test fun customPerServing() = shot("69b-food-custom-per-serving") { CustomFoodScreen(f.custom, "", {}, {}, onDelete = {}) }


    // Targets, profile, support, settings, downloads, Today card
    @Test fun targets() = shot("71-diet-targets") { TargetsScreen(f.ui(), {}, {}, {}) }
    @Test fun targetsFloor() = shot("71b-diet-targets-floor") {
        TargetsScreen(f.ui(profile = f.profile.copy(sexForEstimate = "F", heightCm = 152.0, activity = "SEDENTARY", ratePctPerWeek = 0.75), weight = 50.0), {}, {}, {})
    }
    @Test fun targetsNone() = shot("71c-diet-targets-none") { TargetsScreen(f.ui(safety = NoTargetsReason.HEALTH_CONDITION), {}, {}, {}) }
    @Test fun profile() = shot("72-diet-profile") { ProfileScreen(f.ui(), true, { _, _ -> }, {}, {}) }
    @Test fun support() = shot("73-diet-support") { SupportScreen {} }
    @Test fun settings() = shot("74-diet-settings") { DietSettingsScreen(f.ui(), object : DietSettingsActions {}) }
    @Test fun settingsLower() = shot("74b-diet-settings-lower", before = scrollTo(12)) { DietSettingsScreen(f.ui(), object : DietSettingsActions {}) }
    @Test fun settingsDelete() = shot("74c-diet-settings-delete") { DietSettingsScreen(f.ui(), object : DietSettingsActions {}, confirmOpen = true) }
    @Test fun packsEmpty() = shot("75-diet-downloads-empty") { PacksScreen(f.ui(pack = f.notInstalled), true, {}, none, {}, {}) }
    @Test fun packs() = shot("75b-diet-downloads") { PacksScreen(f.ui(), true, {}, none, {}, {}) }

    @Test fun todayCard() = shot("76-today-food-card", before = scrollTo(6)) {
        val repo = TestData.repo
        val s = TestData.planned
        val d = TestData.wednesday
        AppFrame(Routes.TODAY) {
            TodayScreen(
                TodayModel.state(repo, s, d), TodayModel.week(repo, s, d), d, {}, {}, {}, {}, {},
                foodCard = { FoodTodayCard(f.ui(), {}, {}) },
            )
        }
    }
    @Test fun todayCardMinor() = shot("76b-today-food-card-diary", before = scrollTo(6)) {
        val repo = TestData.repo
        val s = TestData.planned
        val d = TestData.wednesday
        AppFrame(Routes.TODAY) {
            TodayScreen(
                TodayModel.state(repo, s, d), TodayModel.week(repo, s, d), d, {}, {}, {}, {}, {},
                foodCard = { FoodTodayCard(f.ui(settings = DietSettings(setupState = SetupState.DIARY), profile = f.profile.copy(birthYear = 2011)), {}, {}) },
            )
        }
    }

    companion object {
        val HINDI = setOf(
            "60-food-setup-intro", "61-food-setup-about", "62-food-setup-body", "63-food-setup-goal", "64-food-log", "64b-food-log-slots",
            "64f-food-log-hide-calories", "66-food-search", "66b-food-search-recent", "67-food-serving-dal", "71-diet-targets",
            "73-diet-support", "74-diet-settings", "76-today-food-card",
            "65-food-body", "77-body-weigh-in", "78-body-measure", "71e-diet-targets-learning",
        )
    }
}
