package app.klabs.kinetry.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createComposeRule
import app.klabs.kinetry.camera.CoachFeed
import app.klabs.kinetry.core.coach.NoRepReason
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.ui.camera.CoachActions
import app.klabs.kinetry.ui.camera.CoachErrorScreen
import app.klabs.kinetry.ui.camera.CoachScreen
import app.klabs.kinetry.ui.camera.CoachSummarySheet
import app.klabs.kinetry.ui.camera.CoachUi
import app.klabs.kinetry.ui.camera.FakePreview
import app.klabs.kinetry.ui.camera.NoRepFlash
import app.klabs.kinetry.ui.camera.SummaryUi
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

/**
 * The camera coach's screens (always dark chrome), with a flat stand-in for the camera picture and
 * synthetic landmarks run through the real pipeline and coach. Pictures: build/screens/5x-coach-*.png.
 */
abstract class CameraShotsBase(private val suffix: String, private val hindi: Boolean = false) {
    @get:Rule val rule = createComposeRule()

    @Before fun onlyWhenAsked() {
        assumeTrue(System.getProperty("kt.screens") == "true")
    }

    protected val repo: ContentRepository get() = if (hindi) TestData.repoHi else TestData.repo

    protected fun shot(name: String, advanceMs: Long = 3_000, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            KinetryTheme(darkTheme = true, reduceMotion = ReduceMotionChoice.OFF) {
                CompositionLocalProvider(LocalFreezeGlyphs provides true) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(advanceMs)
        captureScreenRoboImage("build/screens/$name-$suffix.png")
    }

    /** The UI's cue words, read now (the app reads the cue file in the background). */
    @Composable
    private fun cueText(): CueText {
        val context = LocalContext.current
        val locale = LocalConfiguration.current.locales[0]
        return remember(locale) { CueText.load(context, locale) }
    }

    @Composable
    protected fun Coach(ui: CoachUi, summary: SummaryUi? = null, bright: Boolean = false) {
        val words = cueText()
        CoachScreen(
            ui, words, CoachActions.None, preview = { FakePreview(bright = bright) },
            overlay = summary?.let { s -> @Composable { CoachSummarySheet(s, words, {}, {}, {}) } },
        )
    }

    /** The motion replay screen at [playheadMs] ([playing] shows Pause; the playhead stays put for the picture). */
    @Composable
    protected fun Replay(
        feeds: app.klabs.kinetry.ui.replay.ReplayFeeds, id: String, playheadMs: Long, playing: Boolean = false,
        sheet: app.klabs.kinetry.ui.replay.ReplaySheet? = null,
    ) {
        app.klabs.kinetry.ui.replay.ReplayScreen(
            feeds, repo.exercise(id), mirrorPreference = true, cueText = cueText(), onBack = {},
            initialPlayheadMs = playheadMs, initialPlaying = playing, initialSheet = sheet, frozen = true,
        )
    }

    protected val squatReplay by lazy { ReplayFixtures.squats(repo) }

    /** The summary's replay row for the same squat set as [squatReplay]: its real length and file size. */
    protected fun squatReplayRow(): app.klabs.kinetry.ui.camera.ReplayRow {
        val f = ReplayFixtures.squats(repo)
        return app.klabs.kinetry.ui.camera.ReplayRow("x", (f.timeline.durationMs / 1000).toInt(), ReplayFixtures.lastSize)
    }

    /** Mid-way down the third rep. */
    protected fun midRep(f: app.klabs.kinetry.ui.replay.ReplayFeeds): Long =
        f.timeline.attempts.filter { it.counted }[2].let { it.startMs + (it.bottomMs - it.startMs) * 3 / 4 }

    /** Just after the shallow rep: NO REP · DEPTH and "Go a bit lower". */
    protected fun afterNoRep(f: app.klabs.kinetry.ui.replay.ReplayFeeds): Long =
        f.timeline.attempts.first { !it.counted }.endMs + 450

    protected fun ui(id: String, feed: CoachFeed, hold: Int? = null, noRep: NoRepFlash? = null, perf: Boolean = false) =
        CameraFixtures.ui(repo, id, feed, hold = hold).copy(noRep = noRep, showPerf = perf)

    protected fun summary(id: String, s: SessionSummary, fromPlayer: Boolean = false, confirm: Boolean = false): SummaryUi {
        val e = repo.exercise(id)!!
        return SummaryUi(e, e.camera!!, s, fromPlayer = fromPlayer, confirmDiscard = confirm)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ScreenshotsTestCamera : CameraShotsBase("dark") {
    @Test fun setupNotFramed() = shot("51-coach-setup") { Coach(ui("squat", CameraFixtures.setupNotFramed())) }
    @Test fun setupCountdown() = shot("51b-coach-countdown") { Coach(ui("squat", CameraFixtures.setupCountdown())) }
    @Test fun liveMidRep() = shot("52-coach-live-squat") { Coach(ui("squat", CameraFixtures.squatMidRep())) }
    @Test fun liveFault() = shot("52b-coach-fault-chest-up") { Coach(ui("squat", CameraFixtures.squatLean())) }
    @Test fun livePaused() = shot("52c-coach-paused") { Coach(ui("squat", CameraFixtures.squatPaused())) }
    @Test fun liveNoRep() = shot("52d-coach-no-rep", advanceMs = 110) {
        Coach(ui("squat", CameraFixtures.squatNoRep(), noRep = NoRepFlash(NoRepReason.DEPTH, 1)))
    }
    @Test fun livePerf() = shot("52e-coach-performance") { Coach(ui("squat", CameraFixtures.squatMidRep(), perf = true)) }
    @Test fun plank() = shot("53-coach-plank-hold") { Coach(ui("plank", CameraFixtures.plank(), hold = 30)) }
    @Test fun tree() = shot("54-coach-tree-hold") { Coach(ui("tree_pose", CameraFixtures.tree(), hold = 30)) }
    @Test fun treeSwitch() = shot("54b-coach-tree-switch-sides") { Coach(ui("tree_pose", CameraFixtures.treeSwitch(), hold = 30)) }
    @Test fun summaryReps() = shot("55-coach-summary") {
        Coach(ui("squat", CameraFixtures.squatMidRep()), summary("squat", CameraFixtures.squatSummary()))
    }
    @Test fun summaryPlayer() = shot("55b-coach-summary-discard") {
        Coach(ui("squat", CameraFixtures.squatMidRep()), summary("squat", CameraFixtures.squatSummary(), fromPlayer = true, confirm = true))
    }
    @Test fun summaryHold() = shot("55c-coach-summary-hold") {
        Coach(ui("tree_pose", CameraFixtures.tree(), hold = 30), summary("tree_pose", CameraFixtures.treeSummary(), fromPlayer = true))
    }
    @Test fun error() = shot("56-coach-cant-start") { CoachErrorScreen({}, {}) }

    @Config(qualifiers = "w800dp-h360dp-xxhdpi")
    @Test fun landscape() = shot("57-coach-landscape") { Coach(ui("squat", CameraFixtures.squatLandscape())) }

    @Config(qualifiers = "w800dp-h360dp-xxhdpi")
    @Test fun landscapeFault() = shot("57b-coach-landscape-fault") { Coach(ui("squat", CameraFixtures.squatLeanLandscape())) }

    @Config(qualifiers = "w800dp-h360dp-xxhdpi")
    @Test fun landscapeSetup() = shot("57d-coach-landscape-setup") { Coach(ui("squat", CameraFixtures.setupNotFramed())) }

    // The person right of centre: the rail moves to the left so it never covers them.
    @Config(qualifiers = "w800dp-h360dp-xxhdpi")
    @Test fun landscapePersonRight() = shot("57e-coach-landscape-person-right") { Coach(ui("squat", CameraFixtures.squatLeanLandscapeRight(), perf = true)) }

    // A white wall and a window behind the skeleton and the numerals (real rooms aren't graphite).
    @Test fun brightRoom() = shot("58-coach-bright-room") { Coach(ui("squat", CameraFixtures.squatLean()), bright = true) }
    @Test fun brightRoomSetup() = shot("58b-coach-bright-room-setup") { Coach(ui("squat", CameraFixtures.setupNotFramed()), bright = true) }
    @Test fun jackFront() = shot("51c-coach-setup-front") { Coach(ui("jumping_jack", CameraFixtures.setupNotFramedFront())) }
    @Test fun permissionTree() = shot("09c-camera-permission-tree") { app.klabs.kinetry.ui.camera.CameraPermissionScreen(repo.exercise("tree_pose")!!, {}, {}, {}) }
    @Test fun denied() = shot("09d-camera-denied-settings") { app.klabs.kinetry.ui.camera.CameraDeniedScreen({}, {}, {}, openSettings = true) }
    @Test fun errorRetry() = shot("56b-coach-cant-start-retry") { CoachErrorScreen({}, {}, onRetry = {}) }

    // Motion replays.
    @Test fun replayPlaying() = shot("59-replay-playing") { Replay(squatReplay, "squat", midRep(squatReplay), playing = true) }
    @Test fun replayPausedNoRep() = shot("59b-replay-paused-no-rep") { Replay(squatReplay, "squat", afterNoRep(squatReplay)) }
    @Test fun replayHold() = shot("59c-replay-hold") {
        val f = ReplayFixtures.plank(repo)
        Replay(f, "plank", f.timeline.lostForm.first().first + 700)
    }
    @Test fun replayPartial() = shot("59d-replay-partial") {
        val f = ReplayFixtures.squats(repo, cutBytes = 300)
        Replay(f, "squat", midRep(f))
    }
    @Test fun replayReps() = shot("59f-replay-reps-sheet") {
        Replay(squatReplay, "squat", afterNoRep(squatReplay), sheet = app.klabs.kinetry.ui.replay.ReplaySheet.REPS)
    }
    @Test fun replayExport() = shot("59g-replay-tuning-sheet") {
        Replay(squatReplay, "squat", midRep(squatReplay), sheet = app.klabs.kinetry.ui.replay.ReplaySheet.EXPORT)
    }

    @Config(qualifiers = "w800dp-h360dp-xxhdpi")
    @Test fun replayLandscape() = shot("59e-replay-landscape") { Replay(squatReplay, "squat", midRep(squatReplay), playing = true) }

    @Test fun summaryReplay() = shot("55d-coach-summary-replay") {
        Coach(ui("squat", CameraFixtures.squatMidRep()), summary("squat", CameraFixtures.squatSummary()).copy(replay = squatReplayRow()))
    }
    @Test fun summaryReplayHint() = shot("55e-coach-summary-replay-hint") {
        Coach(ui("squat", CameraFixtures.squatMidRep()), summary("squat", CameraFixtures.squatSummary()).copy(replayHint = true))
    }
    @Test fun setupSavingMotion() = shot("51d-coach-setup-motion-saved") { Coach(ui("squat", CameraFixtures.setupNotFramed()).copy(savingMotion = true)) }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 1.6f)
class ScreenshotsTestCameraBig : CameraShotsBase("big-text") {
    @Test fun setupNotFramed() = shot("51-coach-setup") { Coach(ui("squat", CameraFixtures.setupNotFramed())) }
    @Test fun setupCountdown() = shot("51b-coach-countdown") { Coach(ui("squat", CameraFixtures.setupCountdown())) }

    @Config(qualifiers = "w800dp-h360dp-xxhdpi")
    @Test fun landscapeFault() = shot("57c-coach-landscape-big-text") { Coach(ui("squat", CameraFixtures.squatLeanLandscape())) }
    @Test fun liveFault() = shot("52b-coach-fault-chest-up") { Coach(ui("squat", CameraFixtures.squatLean())) }
    @Test fun summaryReps() = shot("55-coach-summary") {
        Coach(ui("squat", CameraFixtures.squatMidRep()), summary("squat", CameraFixtures.squatSummary()))
    }
    @Test fun replayPlaying() = shot("59-replay-playing") { Replay(squatReplay, "squat", midRep(squatReplay), playing = true) }
    @Test fun replayHold() = shot("59c-replay-hold") {
        val f = ReplayFixtures.plank(repo)
        Replay(f, "plank", f.timeline.lostForm.first().first + 700)
    }
    @Test fun summaryReplay() = shot("55d-coach-summary-replay") {
        Coach(ui("squat", CameraFixtures.squatMidRep()), summary("squat", CameraFixtures.squatSummary()).copy(replay = squatReplayRow()))
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class ScreenshotsTestCameraHindi : CameraShotsBase("hindi", hindi = true) {
    @Test fun setupNotFramed() = shot("51-coach-setup") { Coach(ui("squat", CameraFixtures.setupNotFramed())) }
    @Test fun setupCountdown() = shot("51b-coach-countdown") { Coach(ui("squat", CameraFixtures.setupCountdown())) }
    @Test fun permission() = shot("09-camera-permission") { app.klabs.kinetry.ui.camera.CameraPermissionScreen(repo.exercise("squat")!!, {}, {}, {}) }
    @Test fun permissionYoga() = shot("09c-camera-permission-tree") { app.klabs.kinetry.ui.camera.CameraPermissionScreen(repo.exercise("tree_pose")!!, {}, {}, {}) }
    @Test fun liveFault() = shot("52b-coach-fault-chest-up") { Coach(ui("squat", CameraFixtures.squatLean())) }
    @Test fun tree() = shot("54-coach-tree-hold") { Coach(ui("tree_pose", CameraFixtures.tree(), hold = 30)) }
    @Test fun summaryReps() = shot("55-coach-summary") {
        Coach(ui("squat", CameraFixtures.squatMidRep()), summary("squat", CameraFixtures.squatSummary()))
    }
    @Test fun replayPlaying() = shot("59-replay-playing") { Replay(squatReplay, "squat", midRep(squatReplay), playing = true) }
    @Test fun replayPausedNoRep() = shot("59b-replay-paused-no-rep") { Replay(squatReplay, "squat", afterNoRep(squatReplay)) }
    // The longest cue (it wraps) at 1.6×: the card sits under the figure, never over the feet.
    @Config(fontScale = 1.6f)
    @Test fun replayPausedNoRepBig() = shot("59b-replay-paused-no-rep-big-text") { Replay(squatReplay, "squat", afterNoRep(squatReplay)) }
    @Test fun summaryReplay() = shot("55d-coach-summary-replay") {
        Coach(ui("squat", CameraFixtures.squatMidRep()), summary("squat", CameraFixtures.squatSummary()).copy(replay = squatReplayRow()))
    }
}
