package app.klabs.kinetry.camera

import android.view.View
import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.log.CameraSet
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.run
import app.klabs.kinetry.ui.TestData
import app.klabs.kinetry.ui.camera.CameraSetCodec
import app.klabs.kinetry.ui.camera.SummaryCodec
import app.klabs.kinetry.ui.kit.ScreenOnHolds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The M3 review fixes: the landmarker is closed on the coach thread after any detection being handed
 * over (and closed at once if it finishes loading after the screen left), the countdown ignores late
 * frames and restarts after a gap, the hand-back names its exercise, the summary survives as saved
 * state, keep-screen-on is counted, and the framing meter's body ruler.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CameraFixesTest {
    private var now = 0L
    private val spec get() = TestData.repo.exercise("squat")!!.camera!!
    private val squat = archetypePoses("squat").let { p -> { t: Double -> GlyphPose.lerp(p[0], p[1], t) } }

    // --- B1: close is ordered after a detection in flight; a late-loading model is closed ----------

    @Test fun closeOnTheCoachThreadWaitsForTheDetectionBeingHandedOver() {
        val coach = Executors.newSingleThreadExecutor()
        val p = CoachPipeline<PoseFrame>(Coaches.session(spec), coach, { now })
        val log = Collections.synchronizedList(mutableListOf<String>())
        val inside = CountDownLatch(1)
        val release = CountDownLatch(1)
        p.attach(object : Landmarker<PoseFrame> {
            override fun detectAsync(input: PoseFrame, timestampMs: Long) {
                log += "detect"
                inside.countDown()
                release.await(5, TimeUnit.SECONDS)
                log += "detected"
            }
            override fun close() {
                log += "close"
            }
        })
        val f = SyntheticPose(GlyphView.SIDE).frame(0, squat(0.0))
        // The camera's analysis runs on the coach thread, as in the app.
        coach.execute { p.offer(0) { f } }
        assertTrue(inside.await(5, TimeUnit.SECONDS))
        // What the view model's onCleared does: close on the same thread.
        coach.execute { p.close() }
        Thread.sleep(60)
        assertFalse("closed while MediaPipe was still taking the frame", "close" in log)
        release.countDown()
        coach.shutdown()
        assertTrue(coach.awaitTermination(5, TimeUnit.SECONDS))
        assertEquals(listOf("detect", "detected", "close"), log.toList())
        assertFalse(p.offer(33) { f })
    }

    @Test fun aModelThatFinishesLoadingAfterTheScreenLeftIsClosedAtOnce() {
        val p = CoachPipeline<PoseFrame>(Coaches.session(spec), Executor { it.run() }, { now })
        p.close()
        var closed = false
        var detected = false
        p.attach(object : Landmarker<PoseFrame> {
            override fun detectAsync(input: PoseFrame, timestampMs: Long) { detected = true }
            override fun close() { closed = true }
        })
        assertTrue("the graph would leak", closed)
        assertFalse(p.offer(0) { SyntheticPose(GlyphView.SIDE).frame(0, squat(0.0)) })
        assertFalse(detected)
    }

    @Test fun aDetectorErrorBeforeAnyResultIsNotLatched() {
        // The screen gives up only when errors aren't followed by any result.
        val p = CoachPipeline<PoseFrame>(Coaches.session(spec), Executor { it.run() }, { now })
        assertEquals(Long.MIN_VALUE, p.lastResultAt)
        p.onError(IllegalStateException("first frame failed"))
        now = 500
        val f = SyntheticPose(GlyphView.SIDE).frame(500, squat(0.0))
        p.onResult(PoseResult(500, f.landmarks, f.width, f.height, 20))
        assertEquals(500L, p.lastResultAt)
        assertNotNull(p.feed.value.pose)
    }

    // --- The countdown ------------------------------------------------------------------------------

    @Test fun aLateFrameNeverCountsTheCountdownBackUp() {
        val g = SetupGate()
        var t = 0L
        val seen = mutableListOf<Int>()
        while (t < 4500) {
            g.update(t, true).countdown?.let { if (seen.lastOrNull() != it) seen += it }
            if (t > 1500) g.update(t - 900, true).countdown?.let { if (seen.lastOrNull() != it) seen += it }
            t += 33
        }
        assertEquals(listOf(3, 2, 1), seen)
    }

    @Test fun aGapInFramesDuringTheCountdownStartsSetupAgain() {
        // The app went to the background mid-countdown: no jump straight to counting on return.
        val g = SetupGate()
        var t = 0L
        while (t < 1600) { g.update(t, true); t += 33 }
        assertEquals(CoachPhase.COUNTDOWN, g.update(t, true).phase)
        assertEquals(CoachPhase.SETUP, g.update(t + 5000, true).phase)
    }

    // --- Hand-back and saved state -------------------------------------------------------------------

    @Test fun theHandBackNamesItsExerciseAndIsDroppedForAnother() {
        val set = CameraSet(reps = 8, flaggedReps = 1, activeSec = 40, topCue = "cue.go_lower")
        val json = CameraSetCodec.encode(set, "squat")
        assertEquals(set, CameraSetCodec.decodeFor(json, "squat"))
        assertNull("the player has moved on to another move", CameraSetCodec.decodeFor(json, "push_up"))
        assertEquals(set, CameraSetCodec.decode(json))
        // Older builds wrote no exercise: still logged.
        assertEquals(set, CameraSetCodec.decodeFor(CameraSetCodec.encode(set), "push_up"))
        assertNull(CameraSetCodec.decodeFor(null, "squat"))
    }

    @Test fun theSummarySurvivesAsSavedState() {
        val p = CoachPipeline<PoseFrame>(Coaches.session(spec), Executor { it.run() }, { now })
        p.attach(object : Landmarker<PoseFrame> {
            override fun detectAsync(input: PoseFrame, timestampMs: Long) =
                p.onResult(PoseResult(timestampMs, input.landmarks, input.width, input.height, 20))
            override fun close() = Unit
        })
        p.startNow()
        val depths = listOf(0.95, 0.5, 0.95)
        val frames = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0).run(0, 1000 + depths.size * 1500L + 1000, { t ->
            val local = t - 1000
            if (local < 0 || local >= depths.size * 1500) squat(0.0) else squat(depths[(local / 1500).toInt()] * cycle(local % 1500, 1500))
        })
        for (f in frames) { now = f.timestampMs; p.offer(f.timestampMs) { f } }
        var sum: app.klabs.kinetry.core.coach.SessionSummary? = null
        p.end { sum = it }
        val s = sum!!
        assertTrue(s.traces.isNotEmpty())
        val back = SummaryCodec.decode(SummaryCodec.encode(s))
        assertEquals(s, back)
        assertNull(SummaryCodec.decode("{broken"))
    }

    // --- Keep-screen-on ------------------------------------------------------------------------------

    @Test fun keepScreenOnIsCountedSoTheCoachAndThePlayerCanHandOver() {
        val root = View(RuntimeEnvironment.getApplication())
        // Player open, coach opened on top, then the player's screen disposed after the transition.
        ScreenOnHolds.acquire(root)
        ScreenOnHolds.acquire(root)
        ScreenOnHolds.release(root)
        assertTrue("the screen would sleep mid-set", root.keepScreenOn)
        // Back to the player: it takes hold again before the coach lets go.
        ScreenOnHolds.acquire(root)
        ScreenOnHolds.release(root)
        assertTrue(root.keepScreenOn)
        ScreenOnHolds.release(root)
        assertFalse(root.keepScreenOn)
        ScreenOnHolds.release(root)
        assertEquals(0, ScreenOnHolds.count(root))
    }

    // --- The framing meter ---------------------------------------------------------------------------

    @Test fun theBodyRulerShowsWhichPartIsOutAndDimPartsAreNotSeen() {
        val gen = SyntheticPose(GlyphView.SIDE)
        val f = gen.frame(0, squat(0.0))
        assertEquals(FramingMeter.ALL, FramingMeter.regions(f, CameraView.SIDE))
        // Feet below the frame.
        val low = f.copy(landmarks = f.landmarks.mapIndexed { i, l -> if (i in FEET) l.copy(y = 1.05f) else l })
        val r = FramingMeter.regions(low, CameraView.SIDE)
        assertEquals(0, r and FramingMeter.FEET)
        assertEquals(FramingMeter.FEET, FramingMeter.missing(r))
        // Head out: named when the feet are in.
        val noHead = FramingMeter.ALL and FramingMeter.HEAD.inv()
        assertEquals(FramingMeter.HEAD, FramingMeter.missing(noHead))
        assertNull(FramingMeter.missing(FramingMeter.ALL))
        // Low light: everything there but seen dimly, so the ruler isn't full while paused.
        val dim = gen.frame(0, squat(0.0), visibility = 0.35f)
        assertTrue(FramingMeter.segments(dim, CameraView.SIDE) < 5)
    }

    @Test fun theChromeOnlyChangesWhenWhatItShowsChanges() {
        val p = CoachPipeline<PoseFrame>(Coaches.session(spec), Executor { it.run() }, { now }, spec = spec)
        p.attach(object : Landmarker<PoseFrame> {
            override fun detectAsync(input: PoseFrame, timestampMs: Long) =
                p.onResult(PoseResult(timestampMs, input.landmarks, input.width, input.height, 20))
            override fun close() = Unit
        })
        p.startNow()
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0)
        val chromes = mutableListOf<CoachFeed>()
        var feeds = 0
        for (f in gen.run(0, 1000, { squat(0.0) })) {
            now = f.timestampMs
            p.offer(f.timestampMs) { f }
            feeds++
            chromes += p.feed.value.chrome()
        }
        // Standing still: the landmarks change every frame, the chrome hardly ever.
        assertTrue("chrome changed ${chromes.distinct().size} times in $feeds frames", chromes.distinct().size <= 4)
        // The overlay's marks are worked out on the coach thread, not while drawing.
        assertNotNull(p.feed.value.marks?.key)
        assertNull(p.feed.value.chrome().marks)
        assertNull(p.feed.value.chrome().pose)
    }

    private companion object {
        val FEET = setOf(
            PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE, PoseLandmark.LEFT_HEEL, PoseLandmark.RIGHT_HEEL,
            PoseLandmark.LEFT_FOOT_INDEX, PoseLandmark.RIGHT_FOOT_INDEX,
        )
    }
}
