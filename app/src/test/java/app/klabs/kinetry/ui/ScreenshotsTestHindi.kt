package app.klabs.kinetry.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import app.klabs.kinetry.ui.screens.ExerciseDetailScreen
import app.klabs.kinetry.ui.screens.LibraryScreen
import app.klabs.kinetry.ui.screens.PlanDetailScreen
import app.klabs.kinetry.ui.screens.PlansScreen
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

    /** Hindi content (names, cues, plans), as the app loads it when the UI is in Hindi. */
    private val repo get() = TestData.repoHi

    /** A player fixture with its title in Hindi too (the fixtures are built from the English plan names). */
    private fun hi(f: Pair<app.klabs.kinetry.core.log.PlayerState, Long>): Pair<app.klabs.kinetry.core.log.PlayerState, Long> {
        val (st, now) = f
        val p = st.source.planId?.let(repo::program) ?: return f
        val day = st.source.planDay?.let { p.days.getOrNull(it) } ?: return f
        return st.copy(source = st.source.copy(title = "${p.name} · ${day.name}")) to now
    }

    // The shared fixture (UI recheck minor 13): the same plan and history as the English 05 and 48.
    @Test fun today() = shot("05-today") {
        val s = TestData.planned
        val d = TestData.wednesday
        val utc = java.time.ZoneOffset.UTC
        val history = TestData.history
        val done = LogModel.doneByDay(history, utc) { repo.exercise(it)?.discipline }
        val last = history.first()
        val names = DisciplineOrder.associateWith { disciplineLabel(it).lowercase() }
        TodayScreen(
            TodayModel.state(repo, s, d), LogModel.withDone(TodayModel.week(repo, s, d), done), d, {}, {}, {}, {}, {},
            log = TodayLog(
                last = last,
                insight = LogModel.lastInsight(last, history, repo, d, s.unit, utc) { names.getValue(it) },
                unit = s.unit, zone = utc,
                title = { app.klabs.kinetry.ui.screens.sessionTitle(it, repo, repo::program) },
                disciplines = { app.klabs.kinetry.ui.screens.disciplinesOf(it, repo) },
            ),
        )
    }

    @Test fun todayRest() = shot("06-today-rest-day") {
        val s = TestData.planned
        val d = TestData.thursday
        TodayScreen(TodayModel.state(repo, s, d), TodayModel.week(repo, s, d), d, {}, {}, {}, {}, {})
    }

    @Test fun plans() = shot("23-plans") { PlansScreen(repo, null, TestData.wednesday) {} }

    @Test fun planWeeks() = shot("26-plan-detail-weeks") {
        PlanDetailScreen(repo, repo.program("upper_lower_4day")!!, null, TestData.wednesday, 0b0010101, {}, {}, {}, {})
    }

    @Test fun library() = shot("11-library") { LibraryScreen(repo, LibraryQuery(), {}, {}) }

    @Test fun detail() = shot("16-detail-squat") {
        val e = repo.exercise("squat")!!
        ExerciseDetailScreen(e, null, {}, inNextSession = false, onToggleNext = {}, onOpenExercise = {}, onCheckForm = {})
    }

    @Test fun cameraPermission() = shot("09-camera-permission") {
        app.klabs.kinetry.ui.camera.CameraPermissionScreen(repo.exercise("squat")!!, {}, {}, {})
    }

    @Test fun settings() = shot("29-settings") { SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}) }

    @Test fun settingsHealth() = shot("47e-settings-health-connect-on") {
        androidx.compose.runtime.CompositionLocalProvider(
            app.klabs.kinetry.ui.health.LocalHealthConnectState provides
                app.klabs.kinetry.ui.health.HealthConnectState(app.klabs.kinetry.data.HealthConnectStatus.AVAILABLE, granted = true),
        ) {
            SettingsScreen(TestData.fresh.copy(healthConnect = true), "0.1.0-debug", {}, {}, {}, {}, listState = androidx.compose.foundation.lazy.rememberLazyListState(14))
        }
    }

    @Test fun settingsSound() = shot("29f-settings-sound-voice") {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}, listState = androidx.compose.foundation.lazy.rememberLazyListState(3))
    }
    @Test fun settingsCueVolume() = shot("29h-settings-cue-volume-sheet") {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}, soundSheetOpen = app.klabs.kinetry.ui.screens.SoundSheet.VOLUME)
    }
    @Test fun settingsSoundMore() = shot("29i-settings-sound-more-sheet") {
        SettingsScreen(
            TestData.fresh, "0.1.0-debug", {}, {}, {}, {}, soundSheetOpen = app.klabs.kinetry.ui.screens.SoundSheet.MORE,
            voiceStatus = app.klabs.kinetry.ui.screens.VoiceStatus(app.klabs.kinetry.core.cue.VoiceMode.ENGLISH, "हिन्दी"),
        )
    }

    @Test fun healthPrivacy() = shot("47g-health-connect-privacy") { app.klabs.kinetry.ui.health.HealthPrivacyScreen {} }

    @Test fun playerStrength() = shot("34-player-strength") {
        val (st, now) = hi(M2Fixtures.strength)
        app.klabs.kinetry.ui.player.PlayerScreen(st, { now }, M2Fixtures.env(content = repo), app.klabs.kinetry.ui.player.PlayerActions.None, null, {}, {}, {})
    }

    @Test fun progress() = shot("39-progress") {
        app.klabs.kinetry.ui.screens.ProgressScreen(TestData.history, repo, TestData.planned, TestData.wednesday, repo::program, {}, {}, zone = java.time.ZoneOffset.UTC)
    }

    @Test fun finish() = shot("38-finish-summary-pr") {
        val (st0, now, sum) = M2Fixtures.finished
        val (st, _) = hi(st0 to now)
        app.klabs.kinetry.ui.player.PlayerScreen(st, { now }, M2Fixtures.env(content = repo), app.klabs.kinetry.ui.player.PlayerActions.None, sum, {}, {}, {})
    }

    @Test fun playerRest() = shot("35-player-rest") {
        val (st, now) = hi(M2Fixtures.resting)
        app.klabs.kinetry.ui.player.PlayerScreen(st, { now }, M2Fixtures.env(content = repo), app.klabs.kinetry.ui.player.PlayerActions.None, null, {}, {}, {})
    }

    @Test fun playerHold() = shot("36-player-hold") {
        val (st, now) = hi(M2Fixtures.hold)
        app.klabs.kinetry.ui.player.PlayerScreen(st, { now }, M2Fixtures.env(content = repo), app.klabs.kinetry.ui.player.PlayerActions.None, null, {}, {}, {})
    }

    @Test fun playerInterval() = shot("37-player-interval") {
        val (st, now) = hi(M2Fixtures.interval)
        app.klabs.kinetry.ui.player.PlayerScreen(st, { now }, M2Fixtures.env(content = repo), app.klabs.kinetry.ui.player.PlayerActions.None, null, {}, {}, {})
    }

    @Test fun progressCharts() = shot("41-progress-volume-minutes") {
        app.klabs.kinetry.ui.screens.ProgressScreen(
            TestData.history, repo, TestData.planned, TestData.wednesday, repo::program, {}, {}, zone = java.time.ZoneOffset.UTC,
            listState = androidx.compose.foundation.lazy.rememberLazyListState(7),
        )
    }

    @Test fun progressForm() = shot("42c-progress-camera-form") {
        app.klabs.kinetry.ui.screens.ProgressScreen(
            TestData.history, repo, TestData.planned, TestData.wednesday, repo::program, {}, {}, zone = java.time.ZoneOffset.UTC,
            initialRange = app.klabs.kinetry.core.log.ProgressRange.M3, cameraForm = TestData.cameraForm,
            listState = androidx.compose.foundation.lazy.rememberLazyListState(11),
        )
    }

    @Test fun progressTable() = shot("42b-progress-minutes-table") {
        app.klabs.kinetry.ui.screens.ProgressScreen(
            TestData.history, repo, TestData.planned, TestData.wednesday, repo::program, {}, {}, zone = java.time.ZoneOffset.UTC,
            initialTables = true, listState = androidx.compose.foundation.lazy.rememberLazyListState(9),
        )
    }

    @Test fun plansCustom() = shot("46-plans-custom") {
        val prog = M2Fixtures.customPlan.toProgram { repo.exercise(it)?.discipline }
        val active = app.klabs.kinetry.data.ActivePlan(prog.id, TestData.plan.start, 0b0010101)
        PlansScreen(repo, active, TestData.wednesday, custom = listOf(prog), doneInPlan = 6) {}
    }

    @Test fun unfinishedPrompt() = shot("50-unfinished-prompt") {
        val (st, now) = hi(M2Fixtures.opened)
        app.klabs.kinetry.ui.player.PlayerScreen(st, { now }, M2Fixtures.env(content = repo), app.klabs.kinetry.ui.player.PlayerActions.None, null, {}, {}, {})
        app.klabs.kinetry.ui.player.UnfinishedPrompt(hi(M2Fixtures.strength).first, {}, {})
    }

    @Test fun planBuilder() = shot("45-plan-builder") {
        app.klabs.kinetry.ui.screens.PlanBuilderScreen(M2Fixtures.customPlan, repo, 90, {}, {}, onDelete = {})
    }

    @Test fun replayExplainer() = shot("29e-settings-motion-replay-explainer") {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}, replayExplainerOpen = true)
    }
    // ---------------------------------------------------------------- M-V and M-Y in Hindi

    @Composable
    private fun VoicedHold(ui: app.klabs.kinetry.ui.player.VoiceUi, ready: Boolean = false) {
        val (st0, now) = hi(M2Fixtures.hold)
        // 2 s into the hold (0:28 left), while the opening line is said.
        val opening = (st0.phase as? app.klabs.kinetry.core.log.Phase.Timing)?.let { st0.copy(phase = it.copy(startedAt = now - 2_000, bankedMs = 0)) } ?: st0
        val st = if (ready) st0.copy(phase = app.klabs.kinetry.core.log.Phase.Ready, firstSideSec = null) else opening
        androidx.compose.runtime.CompositionLocalProvider(app.klabs.kinetry.ui.player.LocalVoiceUi provides ui) {
            app.klabs.kinetry.ui.player.PlayerScreen(st, { now }, M2Fixtures.env(content = repo), app.klabs.kinetry.ui.player.PlayerActions.None, null, {}, {}, {})
        }
    }

    @Test fun playerHoldCaption() = shot("36c-player-hold-caption") {
        VoicedHold(app.klabs.kinetry.ui.player.VoiceUi(caption = app.klabs.kinetry.audio.Caption("वीरभद्रासन दो। 1 मिनट 30 सेकंड इसी स्थिति में रहें।", Long.MAX_VALUE), spoken = true))
    }
    @Test fun playerVoiceEnglish() = shot("36d-player-voice-english") {
        VoicedHold(app.klabs.kinetry.ui.player.VoiceUi(notice = app.klabs.kinetry.core.cue.VoiceMode.ENGLISH, spoken = true, onDismissNotice = {}), ready = true)
    }
    @Test fun playerReleaseCaption() = shot("36e-player-release-caption") {
        val (st, now) = hi(M2Fixtures.strength)
        androidx.compose.runtime.CompositionLocalProvider(
            app.klabs.kinetry.ui.player.LocalVoiceUi provides app.klabs.kinetry.ui.player.VoiceUi(
                caption = app.klabs.kinetry.audio.Caption("धीरे-धीरे वापस आएँ। अगला: बारबेल स्क्वाट।", Long.MAX_VALUE), spoken = true,
            ),
        ) {
            app.klabs.kinetry.ui.player.PlayerScreen(st, { now }, M2Fixtures.env(content = repo), app.klabs.kinetry.ui.player.PlayerActions.None, null, {}, {}, {})
        }
    }
    @Test fun settingsVoiceSpeed() = shot("29k-settings-voice-speed-sheet") {
        SettingsScreen(TestData.fresh, "0.1.0-debug", {}, {}, {}, {}, soundSheetOpen = app.klabs.kinetry.ui.screens.SoundSheet.SPEED)
    }
    @Test fun settingsVideos() = shot("29l-settings-form-videos") {
        SettingsScreen(TestData.fresh.copy(formVideos = true), "0.1.0-debug", {}, {}, {}, {}, listState = androidx.compose.foundation.lazy.rememberLazyListState(9))
    }

    @Composable
    private fun VideoDetail(id: String?, sheet: app.klabs.kinetry.ui.video.VideoSheet? = null) {
        val e = repo.exercise("tree_pose")!!
        ExerciseDetailScreen(
            e, null, {}, inNextSession = false, onToggleNext = {}, onOpenExercise = {},
            listState = androidx.compose.foundation.lazy.rememberLazyListState(if (id == null) 30 else 3),
            video = app.klabs.kinetry.ui.video.FormVideoUi(id, ask = true, onSave = {}, onDontAsk = {}),
            videoSheet = sheet,
        )
    }
    @Test fun detailVideoSet() = shot("16d-detail-video-set") { VideoDetail("dQw4w9WgXcQ") }
    @Test fun detailVideoAdd() = shot("16c-detail-video-add") { VideoDetail(null) }
    @Test fun detailVideoLinkError() = shot("16e-detail-video-link-error") {
        VideoDetail(null)
        app.klabs.kinetry.ui.video.VideoLinkSheet(repo.exercise("tree_pose")!!.name, null, {}, {}, initialText = "https://www.youtube.com.example.org/watch?v=abc")
    }
    @Test fun detailVideoConsent() = shot("16f-detail-video-consent") { VideoDetail("dQw4w9WgXcQ", app.klabs.kinetry.ui.video.VideoSheet.CONSENT) }
}
