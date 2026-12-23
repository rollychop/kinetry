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
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.foundation.layout.padding
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.ContentFilter
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.Equipment
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.ui.kit.BottomItem
import app.klabs.kinetry.ui.kit.KtBottomBar
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.camera.CameraDeniedScreen
import app.klabs.kinetry.ui.camera.CameraPermissionScreen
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
    private fun Frame(route: String, content: @Composable () -> Unit) = AppFrame(route, content)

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
        ExerciseDetailScreen(
            e, e.alternativeId?.let(repo::exercise), {}, inNextSession = added, onToggleNext = {}, onOpenExercise = {}, initialTab = tab,
            onCheckForm = if (hasCoach(e)) ({}) else null,
        )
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

    // The shared fixture (UI recheck minor 13): the same plan and six weeks of history as 48 and Plans.
    @Test fun today() = shot("05-today") { TodayWithLog() }
    @Test fun todayRest() = shot("06-today-rest-day") { Today(TestData.planned, TestData.thursday) }
    @Test fun todayNoPlan() = shot("07-today-no-plan") { Today(TestData.fresh, TestData.wednesday) }
    @Test fun todayScrolled() = shot("08-today-lower", before = { rule.onNode(hasScrollAction()).performScrollToIndex(7) }) {
        Today(TestData.planned, TestData.wednesday)
    }
    @Test fun todayNext() = shot("08b-today-next-session") {
        Today(TestData.planned.copy(nextSession = listOf("goblet_squat", "plank", "downward_dog")), TestData.wednesday)
    }
    @Test fun cameraPermission() = shot("09-camera-permission") { CameraPermissionScreen(repo.exercise("squat")!!, {}, {}, {}) }
    @Test fun cameraPermissionLower() = shot("09b-camera-permission-lower", before = { rule.onNode(hasScrollAction()).performScrollToIndex(9) }) {
        CameraPermissionScreen(repo.exercise("squat")!!, {}, {}, {})
    }
    @Test fun cameraDenied() = shot("09c-camera-denied") { CameraDeniedScreen({}, {}, {}) }
    @Test fun session() = shot("10-session") {
        SessionScreen(SessionInfo.of(repo, repo.program("beginner_bodyweight_3day")!!, 0), {}, {}, onStart = {})
    }
    @Test fun sessionUpperLower() = shot("10b-session-upper") {
        SessionScreen(SessionInfo.of(repo, repo.program("upper_lower_4day")!!, 0), {}, {}, onStart = {})
    }
    @Test fun sessionAdded() = shot("10c-session-added-by-you", before = { rule.onNode(hasScrollAction()).performScrollToIndex(6) }) {
        SessionScreen(
            SessionInfo.of(repo, repo.program("beginner_bodyweight_3day")!!, 0), {}, {}, onStart = {},
            added = listOf("goblet_squat", "downward_dog").mapNotNull(repo::exercise),
        )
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
        // Week 3 of a three-days-a-week plan: the two weeks before it done (fixture kept consistent, minor 22).
        Frame(Routes.PLANS) { PlansScreen(repo, TestData.plan, TestData.wednesday, doneInPlan = 6) {} }
    }
    @Test fun planDetail() = shot("25-plan-detail") { Plan("upper_lower_4day") }
    @Test fun planDetailWeeks() = shot("26-plan-detail-weeks", before = { rule.onNode(hasScrollAction()).performScrollToIndex(5) }) {
        Plan("beginner_bodyweight_3day", TestData.planned)
    }
    @Test fun startPlan() = shot("27-start-plan-sheet") { Plan("beginner_yoga_4wk", sheet = true) }

    @Test fun progress() = shot("28-progress-empty") {
        Frame(Routes.PROGRESS) { ProgressScreen(emptyList(), repo, TestData.fresh, TestData.wednesday, repo::program, {}, {}) }
    }

    @Test fun settings() = shot("29-settings") { SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}) }
    @Test fun settingsCamera() = shot("29b-settings-camera-appearance", before = { rule.onNode(hasScrollAction()).performScrollToIndex(7) }) {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {})
    }
    @Test fun settingsMotion() = shot("29c-settings-motion-data", before = { rule.onNode(hasScrollAction()).performScrollToIndex(12) }) {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {})
    }
    @Test fun settingsLower() = shot("30-settings-about", before = { rule.onNode(hasScrollAction()).performScrollToIndex(17) }) {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {})
    }
    // The merged Settings with the diet module's "Food and body" row (shown only when onDiet is set).
    @Test fun settingsFoodAndBody() = shot("30b-settings-food-and-body", before = { rule.onNode(hasScrollAction()).performScrollToIndex(17) }) {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}, onDiet = {})
    }
    // Sound & voice (M-S): the section, the cue volume sheet and More, with sounds off and Guided.
    @Test fun settingsSound() = shot("29f-settings-sound-voice", before = { rule.onNode(hasScrollAction()).performScrollToIndex(3) }) {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {})
    }
    @Test fun settingsSoundOff() = shot("29g-settings-sound-off-guided", before = { rule.onNode(hasScrollAction()).performScrollToIndex(3) }) {
        SettingsScreen(TestData.fresh.copy(cueSounds = false, voiceCues = false, voiceDetail = app.klabs.kinetry.core.cue.VoiceDetail.GUIDED), "0.1.0-debug", {}, {}, {}, {})
    }
    // The Voice detail control on screen (big text: all three labels at one size).
    @Test fun settingsVoiceDetail() = shot("29j-settings-voice-detail-control") {
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(androidx.compose.ui.unit.Dp(24f))) {
            app.klabs.kinetry.ui.kit.KtSegmented(
                listOf(
                    app.klabs.kinetry.core.cue.VoiceDetail.MINIMAL to androidx.compose.ui.res.stringResource(R.string.voice_detail_minimal),
                    app.klabs.kinetry.core.cue.VoiceDetail.STANDARD to androidx.compose.ui.res.stringResource(R.string.voice_detail_standard),
                    app.klabs.kinetry.core.cue.VoiceDetail.GUIDED to androidx.compose.ui.res.stringResource(R.string.voice_detail_guided),
                ),
                app.klabs.kinetry.core.cue.VoiceDetail.STANDARD, {},
            )
        }
    }
    @Test fun settingsCueVolume() = shot("29h-settings-cue-volume-sheet") {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}, soundSheetOpen = app.klabs.kinetry.ui.screens.SoundSheet.VOLUME)
    }
    @Test fun settingsSoundMore() = shot("29i-settings-sound-more-sheet") {
        SettingsScreen(TestData.fresh.copy(quietOnSilent = true), "0.1.0-debug", {}, {}, {}, {}, soundSheetOpen = app.klabs.kinetry.ui.screens.SoundSheet.MORE, voiceStatus = ownVoice)
    }
    @Test fun settingsRest() = shot("31-settings-rest-sheet") {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}, restSheetOpen = true)
    }
    @Test fun licences() = shot("32-licences") { LicencesScreen({}, {}) }
    @Test fun licencesLower() = shot("32b-licences-software", before = { rule.onNode(hasScrollAction()).performScrollToIndex(5) }) {
        LicencesScreen({}, {})
    }
    @Test fun licenceReader() = shot("32c-licence-reader") {
        LicenceReaderScreen("Bricolage Grotesque", TestData.ofl("OFL-BricolageGrotesque.txt"), onBack = {})
    }
    @Test fun licenceReaderSoftware() = shot("32d-licence-reader-apache") {
        val comp = app.klabs.kinetry.ui.Licences.software.first()
        LicenceReaderScreen(
            comp.name, TestData.ofl("Apache-2.0.txt"), onBack = {}, licence = comp.licence.label, notice = comp.notice,
            facts = listOf("Version" to comp.version!!, "Licence" to comp.licence.label, "Source" to comp.source),
        )
    }
    @Test fun moreApps() = shot("33-more-apps") { MoreAppsScreen({}, {}) }

    // ---------------------------------------------------------------- M2: training log

    private val history get() = TestData.history
    private val utc = java.time.ZoneOffset.UTC
    private val toIndex: (Int) -> () -> Any? = { n -> { rule.onNode(hasScrollToIndexAction()).performScrollToIndex(n) } }

    @Composable
    private fun Player(
        fixture: Pair<app.klabs.kinetry.core.log.PlayerState, Long>,
        summary: app.klabs.kinetry.core.log.SessionSummary? = null,
        scrolledToEnd: Boolean = false,
        editSetId: Long? = null,
        scroll: androidx.compose.foundation.ScrollState? = null,
        saving: Boolean = false,
        saveFailed: Boolean = false,
    ) {
        app.klabs.kinetry.ui.player.PlayerScreen(
            fixture.first, { fixture.second }, M2Fixtures.env(), app.klabs.kinetry.ui.player.PlayerActions.None,
            summary = summary, onSave = {}, onDiscard = {}, onCamera = {}, editSetId = editSetId,
            // Starts past the end (clamped to it): scrolling to a node at 1.6x text never settled.
            scroll = scroll ?: androidx.compose.foundation.rememberScrollState(if (scrolledToEnd) 100_000 else 0),
            saving = saving, saveFailed = saveFailed,
        )
    }

    @Test fun playerStrength() = shot("34-player-strength") { Player(M2Fixtures.strength) }
    /** Scrolled once laid out, so the set table is really in view (an initial offset was clamped to 0). */
    private val tableScroll = androidx.compose.foundation.ScrollState(0)
    private val toTable: () -> Any? = {
        rule.runOnUiThread { kotlinx.coroutines.runBlocking { tableScroll.scrollTo(tableScroll.maxValue) } }
        rule.mainClock.advanceTimeBy(500)
    }
    @Test fun playerStrengthTable() = shot("34b-player-strength-table", before = toTable) { Player(M2Fixtures.strength, scroll = tableScroll) }
    @Test fun playerStrengthEdit() = shot("34c-player-edit-done-set", before = toTable) {
        Player(M2Fixtures.strength, scroll = tableScroll, editSetId = M2Fixtures.strength.first.sets.first().id)
    }
    @Test fun playerRest() = shot("35-player-rest") { Player(M2Fixtures.resting) }
    @Test fun playerRestPaused() = shot("35b-player-rest-paused") {
        val (s, now) = M2Fixtures.resting
        Player(app.klabs.kinetry.core.log.Player.pauseRest(s, now) to now + 30_000)
    }
    @Test fun playerHold() = shot("36-player-hold") { Player(M2Fixtures.hold) }
    @Test fun playerHoldPaused() = shot("36b-player-hold-paused") {
        val (s, now) = M2Fixtures.hold
        Player(app.klabs.kinetry.core.log.Player.pauseTimer(s, now) to now + 5_000)
    }
    @Test fun playerInterval() = shot("37-player-interval") { Player(M2Fixtures.interval) }
    @Test fun finishSummary() = shot("38-finish-summary-pr") {
        val (s, now, sum) = M2Fixtures.finished
        Player(s to now, sum)
    }
    @Test fun finishSaving() = shot("38c-finish-saving") {
        val (s, now, sum) = M2Fixtures.finished
        Player(s to now, sum, saving = true)
    }
    @Test fun finishSaveFailed() = shot("38d-finish-save-failed") {
        val (s, now, sum) = M2Fixtures.finished
        Player(s to now, sum, saveFailed = true)
    }
    @Test fun unfinishedPrompt() = shot("50-unfinished-prompt") {
        Player(M2Fixtures.opened)
        app.klabs.kinetry.ui.player.UnfinishedPrompt(M2Fixtures.strength.first, {}, {})
    }
    @Test fun unfinishedDiscard() = shot("50b-unfinished-discard") {
        Player(M2Fixtures.opened)
        app.klabs.kinetry.ui.player.UnfinishedPrompt(M2Fixtures.strength.first, {}, {}, initialConfirm = true)
    }

    @Composable
    private fun Progress(tables: Boolean = false, filter: app.klabs.kinetry.core.content.Discipline? = null, range: app.klabs.kinetry.core.log.ProgressRange = app.klabs.kinetry.core.log.ProgressRange.W4) =
        Frame(Routes.PROGRESS) {
            app.klabs.kinetry.ui.screens.ProgressScreen(
                history, repo, TestData.planned, TestData.wednesday, repo::program, {}, {},
                zone = utc, initialTables = tables, initialFilter = filter, initialRange = range,
                cameraForm = TestData.cameraForm,
            )
        }

    @Test fun progressTop() = shot("39-progress") { Progress() }
    @Test fun progressE1rm() = shot("40-progress-e1rm", before = toIndex(5)) { Progress() }
    @Test fun progressVolume() = shot("41-progress-volume-minutes", before = toIndex(7)) { Progress() }
    @Test fun progressTables() = shot("42-progress-tables", before = toIndex(5)) { Progress(tables = true) }
    @Test fun progressMinutesTable() = shot("42b-progress-minutes-table", before = toIndex(9)) { Progress(tables = true) }
    @Test fun progressLower() = shot("43-progress-records-sessions", before = toIndex(13)) { Progress() }
    @Test fun progressForm() = shot("42c-progress-camera-form", before = toIndex(11)) { Progress(range = app.klabs.kinetry.core.log.ProgressRange.M3) }
    @Test fun progressFormTable() = shot("42d-progress-camera-form-table", before = toIndex(11)) { Progress(tables = true) }
    @Test fun progressYearVolume() = shot("43c-progress-year-volume", before = toIndex(7)) {
        Progress(range = app.klabs.kinetry.core.log.ProgressRange.Y1)
    }
    @Test fun progressYear() = shot("43b-progress-year-yoga") { Progress(filter = app.klabs.kinetry.core.content.Discipline.YOGA, range = app.klabs.kinetry.core.log.ProgressRange.Y1) }

    @Test fun sessionDetail() = shot("44-session-detail") {
        app.klabs.kinetry.ui.screens.SessionDetailScreen(
            history.first { it.planId == "beginner_barbell_linear" }, repo, TestData.planned, repo::program, {},
            app.klabs.kinetry.ui.screens.SessionEdits.None, zone = utc,
        )
    }

    // A session whose camera-checked sets have motion replays: the trailing play button on those rows.
    @Test fun sessionDetailReplays() = shot("44c-session-detail-replays") {
        val s = history.first { it.planId == "beginner_barbell_linear" }
        val first = s.sets.first().exerciseId
        val replays = s.sets.filter { it.exerciseId == first }.take(2)
            .mapIndexed { i, set -> set.id to "6f0c1d2e-3a4b-4c5d-8e9f-0a1b2c3d4e5$i" }.toMap()
        app.klabs.kinetry.ui.screens.SessionDetailScreen(
            s, repo, TestData.planned, repo::program, {},
            app.klabs.kinetry.ui.screens.SessionEdits.None, zone = utc, replays = replays,
        )
    }

    @Test fun sessionEmpty() = shot("44b-session-empty") {
        val s = history.first { it.planId == "beginner_barbell_linear" }
        app.klabs.kinetry.ui.screens.SessionDetailScreen(
            s.copy(sets = emptyList()), repo, TestData.planned, repo::program, {},
            app.klabs.kinetry.ui.screens.SessionEdits.None, zone = utc,
        )
    }

    @Test fun planBuilder() = shot("45-plan-builder") {
        app.klabs.kinetry.ui.screens.PlanBuilderScreen(M2Fixtures.customPlan, repo, 90, {}, {}, onDelete = {})
    }
    @Test fun planBuilderNew() = shot("45b-plan-builder-picker") {
        app.klabs.kinetry.ui.screens.PlanBuilderScreen(null, repo, 90, {}, {}, pickerOpen = true)
    }
    @Test fun plansCustom() = shot("46-plans-custom") {
        val prog = M2Fixtures.customPlan.toProgram { repo.exercise(it)?.discipline }
        // The same active plan as Today (the shared fixture); the custom plan is listed beside it.
        Frame(Routes.PLANS) { PlansScreen(repo, TestData.plan, TestData.wednesday, custom = listOf(prog), doneInPlan = 6) {} }
    }

    @Test fun settingsData() = shot("47-settings-data", before = { rule.onNode(hasScrollAction()).performScrollToIndex(13) }) {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {})
    }
    private fun healthConnect(name: String, settings: AppSettings, state: app.klabs.kinetry.ui.health.HealthConnectState) =
        shot(name, before = { rule.onNode(hasScrollAction()).performScrollToIndex(14) }) {
            androidx.compose.runtime.CompositionLocalProvider(app.klabs.kinetry.ui.health.LocalHealthConnectState provides state) {
                SettingsScreen(settings, "0.1.0-debug", {}, {}, {}, {})
            }
        }
    @Test fun settingsHealthOff() = healthConnect(
        "47d-settings-health-connect-off", TestData.fresh,
        app.klabs.kinetry.ui.health.HealthConnectState(app.klabs.kinetry.data.HealthConnectStatus.AVAILABLE, granted = false),
    )
    @Test fun settingsHealthOn() = healthConnect(
        "47e-settings-health-connect-on", TestData.fresh.copy(healthConnect = true),
        app.klabs.kinetry.ui.health.HealthConnectState(app.klabs.kinetry.data.HealthConnectStatus.AVAILABLE, granted = true),
    )
    @Test fun settingsHealthMissing() = healthConnect(
        "47f-settings-health-connect-install", TestData.fresh,
        app.klabs.kinetry.ui.health.HealthConnectState(app.klabs.kinetry.data.HealthConnectStatus.NOT_INSTALLED, granted = false),
    )
    @Test fun healthPrivacy() = shot("47g-health-connect-privacy") { app.klabs.kinetry.ui.health.HealthPrivacyScreen {} }

    @Test fun settingsImport() = shot("47b-settings-import-sheet") {
        val text = app.klabs.kinetry.core.log.Exporter.toJson(app.klabs.kinetry.core.log.ExportFile(exportedAt = 1, sessions = history))
        val ok = app.klabs.kinetry.core.log.Importer.parse(text) as app.klabs.kinetry.core.log.ImportResult.Ok
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}, initialDataSheet = app.klabs.kinetry.ui.screens.DataSheet.Import(ok))
    }
    // Motion replays: the Camera coach switch on, its explainer, and the storage row in Data.
    @Test fun settingsReplays() = shot("29d-settings-motion-replays", before = { rule.onNode(hasScrollAction()).performScrollToIndex(7) }) {
        SettingsScreen(TestData.fresh.copy(cameraReplays = true, cameraReplaysExplained = true), "0.1.0-debug", {}, {}, {}, {})
    }
    @Test fun settingsReplayExplainer() = shot("29e-settings-motion-replay-explainer") {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}, replayExplainerOpen = true)
    }
    private val replayData = object : app.klabs.kinetry.ui.screens.DataActions by app.klabs.kinetry.ui.screens.DataActions.None {
        override suspend fun replayUsage() = app.klabs.kinetry.data.ReplayUsage(14, 1_258_291)
    }
    @Test fun settingsDataReplays() = shot("47g-settings-data-replays", before = { rule.onNode(hasScrollAction()).performScrollToIndex(14) }) {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}, data = replayData)
    }
    @Test fun settingsReplayDelete() = shot("47h-settings-delete-replays-sheet") {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}, data = replayData, initialDataSheet = app.klabs.kinetry.ui.screens.DataSheet.DeleteReplays)
    }
    @Test fun settingsDelete() = shot("47c-settings-delete-sheet") {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}, initialDataSheet = app.klabs.kinetry.ui.screens.DataSheet.Delete)
    }

    @Composable
    private fun TodayWithLog() = Frame(Routes.TODAY) {
        val settings = TestData.planned
        val date = TestData.wednesday
        val done = LogModel.doneByDay(history, utc) { repo.exercise(it)?.discipline }
        val last = history.first()
        val names = DisciplineOrder.associateWith { disciplineLabel(it).lowercase() }
        TodayScreen(
            TodayModel.state(repo, settings, date), LogModel.withDone(TodayModel.week(repo, settings, date), done), date,
            onStartSession = {}, onQuickStart = {}, onFormCheck = {}, onOpenPlan = {}, onSettings = {},
            log = TodayLog(
                last = last,
                insight = LogModel.lastInsight(last, history, repo, date, settings.unit, utc) { names.getValue(it) },
                unit = settings.unit, zone = utc,
                title = { app.klabs.kinetry.ui.screens.sessionTitle(it, repo, repo::program) },
                disciplines = { app.klabs.kinetry.ui.screens.disciplinesOf(it, repo) },
            ),
        )
    }

    @Test fun todayHistory() = shot("48-today-history") { TodayWithLog() }
    @Test fun todayHistoryLower() = shot("48b-today-history-week", before = { rule.onNode(hasScrollAction()).performScrollToIndex(3) }) { TodayWithLog() }

    @Test fun detailHistoryData() = shot("49-detail-history-data", before = scrollToTabs) {
        val e = repo.exercise("back_squat")!!
        ExerciseDetailScreen(e, null, {}, inNextSession = false, onToggleNext = {}, onOpenExercise = {}, initialTab = DetailTab.HISTORY, history = history, zone = utc)
    }
    // ---------------------------------------------------------------- M-V spoken yoga timer, M-Y form videos

    private val ownVoice = app.klabs.kinetry.ui.screens.VoiceStatus(app.klabs.kinetry.core.cue.VoiceMode.OWN, "English")

    @Composable
    private fun VoicedPlayer(fixture: Pair<app.klabs.kinetry.core.log.PlayerState, Long>, ui: app.klabs.kinetry.ui.player.VoiceUi) {
        CompositionLocalProvider(app.klabs.kinetry.ui.player.LocalVoiceUi provides ui) { Player(fixture) }
    }

    /** The hold 2 s in (0:28 left), while its opening line is still said: as long as a caption really shows. */
    private val holdOpening: Pair<app.klabs.kinetry.core.log.PlayerState, Long> get() {
        val (s, now) = M2Fixtures.hold
        val p = s.phase as app.klabs.kinetry.core.log.Phase.Timing
        return s.copy(phase = p.copy(startedAt = now - 2_000, bankedMs = 0)) to now
    }
    private fun said(text: String) = app.klabs.kinetry.ui.player.VoiceUi(caption = app.klabs.kinetry.audio.Caption(text, Long.MAX_VALUE), spoken = true)

    @Test fun playerHoldCaption() = shot("36c-player-hold-caption") {
        VoicedPlayer(holdOpening, said("Warrior two. Hold for 1 minute 30 seconds."))
    }
    @Test fun playerVoiceMissing() = shot("36d-player-voice-missing") {
        val (s, now) = M2Fixtures.hold
        VoicedPlayer(
            s.copy(phase = app.klabs.kinetry.core.log.Phase.Ready, firstSideSec = null) to now,
            app.klabs.kinetry.ui.player.VoiceUi(notice = app.klabs.kinetry.core.cue.VoiceMode.TONES, spoken = true, onDismissNotice = {}),
        )
    }
    // A hold followed by a strength move: the release line shows above the bar (design rule 11).
    @Test fun playerReleaseCaption() = shot("36e-player-release-caption") {
        VoicedPlayer(M2Fixtures.strength, said("And release. Next up: Back squat."))
    }
    // Done: the closing line on the summary's header while it is said.
    @Test fun playerDoneCaption() = shot("36f-player-done-caption") {
        val (s, now, sum) = M2Fixtures.finished
        CompositionLocalProvider(app.klabs.kinetry.ui.player.LocalVoiceUi provides said("And release. Well done. Today's practice is complete.")) {
            Player(s to now, sum)
        }
    }
    @Test fun settingsVoiceSpeed() = shot("29k-settings-voice-speed-sheet") {
        SettingsScreen(TestData.fresh.copy(voiceRate = 90), "0.1.0-debug", {}, {}, {}, {}, soundSheetOpen = app.klabs.kinetry.ui.screens.SoundSheet.SPEED)
    }
    @Test fun settingsVideos() = shot("29l-settings-form-videos", before = { rule.onNode(hasScrollAction()).performScrollToIndex(9) }) {
        SettingsScreen(TestData.fresh.copy(formVideos = true), "0.1.0-debug", {}, {}, {}, {})
    }

    @Composable
    private fun VideoDetail(id: String?, sheet: app.klabs.kinetry.ui.video.VideoSheet? = null) {
        val e = repo.exercise("tree_pose")!!
        ExerciseDetailScreen(
            e, null, {}, inNextSession = false, onToggleNext = {}, onOpenExercise = {},
            // With no link the quiet "+ Add" row is under the tab's content: scrolled to the end.
            listState = androidx.compose.foundation.lazy.rememberLazyListState(if (id == null) 30 else 3),
            video = app.klabs.kinetry.ui.video.FormVideoUi(id, ask = true, onSave = {}, onDontAsk = {}),
            videoSheet = sheet,
        )
    }
    @Test fun detailVideoEmpty() = shot("16c-detail-video-add") { VideoDetail(null) }
    @Test fun detailVideoSet() = shot("16d-detail-video-set") { VideoDetail("dQw4w9WgXcQ") }
    @Test fun detailVideoLinkError() = shot("16e-detail-video-link-error") {
        VideoDetail(null)
        app.klabs.kinetry.ui.video.VideoLinkSheet("Tree pose", null, {}, {}, initialText = "https://www.youtube.com.example.org/watch?v=abc")
    }
    @Test fun detailVideoConsent() = shot("16f-detail-video-consent") { VideoDetail("dQw4w9WgXcQ", app.klabs.kinetry.ui.video.VideoSheet.CONSENT) }
    @Test fun detailVideoEdit() = shot("16g-detail-video-edit") { VideoDetail("dQw4w9WgXcQ", app.klabs.kinetry.ui.video.VideoSheet.LINK) }
}
