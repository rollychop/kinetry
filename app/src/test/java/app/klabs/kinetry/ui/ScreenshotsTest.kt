package app.klabs.kinetry.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performScrollToIndex
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.ContentFilter
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.Equipment
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.ui.kit.BottomItem
import app.klabs.kinetry.ui.kit.KtBottomBar
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.screens.CameraSetupScreen
import app.klabs.kinetry.ui.screens.LicenceReaderScreen
import app.klabs.kinetry.ui.screens.DetailTab
import app.klabs.kinetry.ui.screens.ExerciseDetailScreen
import app.klabs.kinetry.ui.screens.FirstRunScreen
import app.klabs.kinetry.ui.screens.LibraryScreen
import app.klabs.kinetry.ui.screens.LicencesScreen
import app.klabs.kinetry.ui.screens.MoreAppsScreen
import app.klabs.kinetry.ui.screens.PlanDetailScreen
import app.klabs.kinetry.ui.screens.PlansScreen
import app.klabs.kinetry.ui.screens.ProgressScreen
import app.klabs.kinetry.ui.screens.SessionScreen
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
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** One way of looking at every screen: light, dark, or light with 1.6× text. */
enum class Look(val suffix: String, val dark: Boolean, val fontScale: Float) {
    LIGHT("light", false, 1f),
    DARK("dark", true, 1f),
    BIG("big-text", false, 1.6f),
}

/**
 * Pictures of every screen and key state in light, dark and 1.6× text, for the UI review.
 * Runs only with -PktScreens=true; the pictures go to app/build/screens/<nn>-<screen>-<look>.png.
 * Light and dark run here; 1.6× text runs in [ScreenshotsTestBig], whose configuration sets the font
 * scale, so bottom sheets (their own window) are scaled too.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ScreenshotsTest(look: Look) : ScreenshotsBase(look) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks(): List<Array<Any>> = listOf(Look.LIGHT, Look.DARK).map { arrayOf<Any>(it) }
    }
}

/** The same pictures at 1.6× text, set through the configuration so every window, sheets included, scales. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 1.6f)
class ScreenshotsTestBig : ScreenshotsBase(Look.BIG)

abstract class ScreenshotsBase(private val look: Look) {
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
        captureScreenRoboImage("build/screens/$name-${look.suffix}.png")
    }

    private val repo get() = TestData.repo

    @Composable
    private fun Frame(route: String, content: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            KtBottomBar(
                listOf(
                    BottomItem(Routes.TODAY, stringResource(R.string.nav_today), KtIcons.Today),
                    BottomItem(Routes.LIBRARY, stringResource(R.string.nav_library), KtIcons.Library),
                    BottomItem(Routes.PROGRESS, stringResource(R.string.nav_progress), KtIcons.Progress),
                    BottomItem(Routes.PLANS, stringResource(R.string.nav_plans), KtIcons.Plans),
                ),
                route,
            ) {}
        }
    }

    @Composable
    private fun Today(settings: AppSettings, date: java.time.LocalDate) = Frame(Routes.TODAY) {
        TodayScreen(
            TodayModel.state(repo, settings, date), TodayModel.week(repo, settings, date), date,
            onStartSession = {}, onQuickStart = {}, onFormCheck = {}, onOpenPlan = {}, onSettings = {},
            nextSession = settings.nextSession.mapNotNull(repo::exercise),
        )
    }

    @Composable
    private fun Library(query: LibraryQuery = LibraryQuery(), filters: Boolean = false) = Frame(Routes.LIBRARY) {
        LibraryScreen(repo, query, {}, {}, filtersOpen = filters)
    }

    @Composable
    private fun Detail(id: String, tab: DetailTab = DetailTab.HOW, added: Boolean = false) {
        val e = repo.exercise(id)!!
        ExerciseDetailScreen(e, e.alternativeId?.let(repo::exercise), {}, inNextSession = added, onToggleNext = {}, onOpenExercise = {}, initialTab = tab)
    }

    @Composable
    private fun Plan(id: String, settings: AppSettings = TestData.fresh, sheet: Boolean = false) {
        val p = repo.program(id)!!
        PlanDetailScreen(repo, p, settings.activePlan, TestData.wednesday, 0b0010101, {}, {}, {}, {}, startSheetOpen = sheet)
    }

    private val scrollToTabs: () -> Any? = { rule.onNode(hasScrollAction()).performScrollToIndex(3) }

    @Test fun firstRunWelcome() = shot("01-first-run-welcome") { FirstRunScreen(AppSettings(), {}) }
    @Test fun firstRunPractise() = shot("02-first-run-practise") {
        FirstRunScreen(AppSettings(disciplines = setOf(Discipline.STRENGTH, Discipline.MOBILITY)), {}, initialStep = 1)
    }
    @Test fun firstRunBasics() = shot("03-first-run-basics") { FirstRunScreen(AppSettings(), {}, initialStep = 2) }
    @Test fun firstRunCamera() = shot("04-first-run-camera") { FirstRunScreen(AppSettings(), {}, initialStep = 3) }

    @Test fun today() = shot("05-today") { Today(TestData.planned, TestData.wednesday) }
    @Test fun todayRest() = shot("06-today-rest-day") { Today(TestData.planned, TestData.thursday) }
    @Test fun todayNoPlan() = shot("07-today-no-plan") { Today(TestData.fresh, TestData.wednesday) }
    @Test fun todayScrolled() = shot("08-today-lower", before = { rule.onNode(hasScrollAction()).performScrollToIndex(7) }) {
        Today(TestData.planned, TestData.wednesday)
    }
    @Test fun todayNext() = shot("08b-today-next-session") {
        Today(TestData.planned.copy(nextSession = listOf("goblet_squat", "plank", "downward_dog")), TestData.wednesday)
    }
    @Test fun cameraSetup() = shot("09-camera-setup") { CameraSetupScreen(repo.exercise("squat"), {}) }
    @Test fun cameraSetupLower() = shot("09b-camera-setup-lower", before = { rule.onNode(hasScrollAction()).performScrollToIndex(8) }) {
        CameraSetupScreen(repo.exercise("squat"), {})
    }
    @Test fun session() = shot("10-session") {
        SessionScreen(SessionInfo.of(repo, repo.program("beginner_bodyweight_3day")!!, 0), {}, {})
    }
    @Test fun sessionUpperLower() = shot("10b-session-upper") {
        SessionScreen(SessionInfo.of(repo, repo.program("upper_lower_4day")!!, 0), {}, {})
    }

    @Test fun library() = shot("11-library") { Library() }
    @Test fun libraryYoga() = shot("12-library-yoga") { Library(LibraryQuery().withDiscipline(Discipline.YOGA)) }
    @Test fun libraryFilters() = shot("13-library-filters") { Library(filters = true) }
    @Test fun libraryFiltered() = shot("14-library-filtered") {
        Library(LibraryQuery(filter = ContentFilter(equipment = setOf(Equipment.DUMBBELL), cameraOnly = false)))
    }
    @Test fun libraryNoResults() = shot("15-library-no-results") {
        Library(LibraryQuery(text = "kettlebell flow", filter = ContentFilter(equipment = setOf(Equipment.BAND))))
    }

    @Test fun detailStrength() = shot("16-detail-squat") { Detail("squat") }
    @Test fun detailAdded() = shot("16b-detail-back-squat-added") { Detail("back_squat", added = true) }
    @Test fun detailScrolled() = shot("17b-detail-scrolled-bar", before = { rule.onNode(hasScrollAction()).performScrollToIndex(3) }) {
        Detail("warrior_2")
    }
    @Test fun detailStrengthHow() = shot("17-detail-squat-how", before = scrollToTabs) { Detail("goblet_squat") }
    @Test fun detailStrengthCues() = shot("18-detail-squat-cues", before = scrollToTabs) { Detail("squat", DetailTab.CUES) }
    @Test fun detailYoga() = shot("19-detail-tree") { Detail("tree_pose") }
    @Test fun detailYogaHow() = shot("20-detail-tree-how", before = scrollToTabs) { Detail("tree_pose") }
    @Test fun detailYogaCues() = shot("21-detail-tree-cues", before = scrollToTabs) { Detail("tree_pose", DetailTab.CUES) }
    @Test fun detailHistory() = shot("22-detail-history", before = scrollToTabs) { Detail("warrior_2", DetailTab.HISTORY) }

    @Test fun plans() = shot("23-plans") { Frame(Routes.PLANS) { PlansScreen(repo, null, TestData.wednesday) {} } }
    @Test fun plansActive() = shot("24-plans-active") {
        Frame(Routes.PLANS) { PlansScreen(repo, TestData.plan, TestData.wednesday) {} }
    }
    @Test fun planDetail() = shot("25-plan-detail") { Plan("upper_lower_4day") }
    @Test fun planDetailWeeks() = shot("26-plan-detail-weeks", before = { rule.onNode(hasScrollAction()).performScrollToIndex(5) }) {
        Plan("beginner_bodyweight_3day", TestData.planned)
    }
    @Test fun startPlan() = shot("27-start-plan-sheet") { Plan("beginner_yoga_4wk", sheet = true) }

    @Test fun progress() = shot("28-progress-empty") { Frame(Routes.PROGRESS) { ProgressScreen {} } }

    @Test fun settings() = shot("29-settings") { SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}) }
    @Test fun settingsCamera() = shot("29b-settings-camera-appearance", before = { rule.onNode(hasScrollAction()).performScrollToIndex(5) }) {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {})
    }
    @Test fun settingsMotion() = shot("29c-settings-motion-data", before = { rule.onNode(hasScrollAction()).performScrollToIndex(8) }) {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {})
    }
    @Test fun settingsLower() = shot("30-settings-about", before = { rule.onNode(hasScrollAction()).performScrollToIndex(12) }) {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {})
    }
    @Test fun settingsRest() = shot("31-settings-rest-sheet") {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}, restSheetOpen = true)
    }
    @Test fun licences() = shot("32-licences") { LicencesScreen({}, {}) }
    @Test fun licencesLower() = shot("32b-licences-software", before = { rule.onNode(hasScrollAction()).performScrollToIndex(5) }) {
        LicencesScreen({}, {})
    }
    @Test fun licenceReader() = shot("32c-licence-reader") {
        LicenceReaderScreen("Bricolage Grotesque", TestData.ofl("OFL-BricolageGrotesque.txt")) {}
    }
    @Test fun moreApps() = shot("33-more-apps") { MoreAppsScreen({}, {}) }
}
