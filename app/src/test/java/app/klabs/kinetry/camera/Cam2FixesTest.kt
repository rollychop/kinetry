package app.klabs.kinetry.camera

import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.log.CameraSet
import app.klabs.kinetry.core.pose.Landmark
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.run
import app.klabs.kinetry.ui.TestData
import app.klabs.kinetry.ui.camera.CameraSetCodec
import app.klabs.kinetry.ui.camera.HandBack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.concurrent.Executor

/**
 * The camera fixes of wip/cam2: End waits for a detection in flight (X2), the hand-back is matched by
 * entry (X3), padded camera rows are packed without allocating (X5), the angle pill follows the cue, the
 * person's side for the landscape rail, and the speech engine choice.
 */
class Cam2FixesTest {
    private var now = 0L
    private val direct = Executor { it.run() }
    private val squatSpec get() = TestData.repo.exercise("squat")!!.camera!!

    /** Holds every frame until told to answer. */
    private class Held(private val p: CoachPipeline<PoseFrame>) : Landmarker<PoseFrame> {
        val pending = ArrayList<Pair<PoseFrame, Long>>()
        var auto = true
        override fun detectAsync(input: PoseFrame, timestampMs: Long) {
            if (auto) answer(input, timestampMs) else pending += input to timestampMs
        }
        fun answer(f: PoseFrame, t: Long) = p.onResult(PoseResult(t, f.landmarks, f.width, f.height, 20))
        fun answerAll() {
            val all = pending.toList()
            pending.clear()
            for ((f, t) in all) answer(f, t)
        }
        override fun close() = Unit
    }

    private val squat = archetypePoses("squat").let { p -> { t: Double -> GlyphPose.lerp(p[0], p[1], t) } }

    // --- X2 ------------------------------------------------------------------------------------------

    @Test fun theLastRepsReturnFrameInFlightAtEndStillCounts() {
        val frames = SyntheticPose(GlyphView.SIDE).run(0, 1000 + 2 * 1500 + 1000, { t ->
            val l = t - 1000
            if (l < 0 || l >= 3000) squat(0.0) else squat(0.95 * cycle(l, 1500))
        })
        // A dry run finds the frame whose answer counts the second rep.
        val dry = CoachPipeline<PoseFrame>(Coaches.session(squatSpec), direct, { now })
        dry.attach(Held(dry))
        dry.startNow()
        var k = -1
        for ((i, f) in frames.withIndex()) {
            now = f.timestampMs
            dry.offer(f.timestampMs) { f }
            if ((dry.feed.value.state?.reps ?: 0) == 2) { k = i; break }
        }
        assertTrue("the dry run counts two reps", k > 0)
        // The real run: that frame is handed over, and End is tapped before its answer comes.
        now = 0
        val p = CoachPipeline<PoseFrame>(Coaches.session(squatSpec), direct, { now }, schedule = { _, _ -> })
        val d = Held(p)
        p.attach(d)
        p.startNow()
        for (f in frames.take(k)) {
            now = f.timestampMs
            p.offer(f.timestampMs) { f }
        }
        assertEquals(1, p.feed.value.state?.reps)
        d.auto = false
        now = frames[k].timestampMs
        assertTrue(p.offer(now) { frames[k] })
        var sum: SessionSummary? = null
        p.end { sum = it }
        assertNull("End waits for the detection in flight", sum)
        d.answerAll()
        assertEquals("the last rep counts", 2, sum!!.reps)
    }

    @Test fun endDoesNotWaitForeverForADetectionThatNeverAnswers() {
        val timers = ArrayList<() -> Unit>()
        val p = CoachPipeline<PoseFrame>(Coaches.session(squatSpec), direct, { now }, schedule = { _, block -> timers += block })
        val d = Held(p).apply { auto = false }
        p.attach(d)
        p.startNow()
        val f = SyntheticPose(GlyphView.SIDE).frame(0, squat(0.0))
        assertTrue(p.offer(0) { f })
        var sum: SessionSummary? = null
        p.end { sum = it }
        assertNull(sum)
        assertEquals(1, timers.size)
        timers.single()()
        assertNotNull("the timer ends the set", sum)
        val first = sum
        // The late answer changes nothing.
        d.answerAll()
        assertEquals(CoachPhase.ENDED, p.feed.value.phase)
        assertTrue(first === sum)
    }

    @Test fun endWithNothingInFlightEndsAtOnce() {
        val p = CoachPipeline<PoseFrame>(Coaches.session(squatSpec), direct, { now }, schedule = { _, _ -> error("no wait needed") })
        p.attach(Held(p))
        p.startNow()
        var sum: SessionSummary? = null
        p.end { sum = it }
        assertNotNull(sum)
    }

    @Test fun closingWhileEndWaitsStillEnds() {
        val p = CoachPipeline<PoseFrame>(Coaches.session(squatSpec), direct, { now }, schedule = { _, _ -> })
        val d = Held(p).apply { auto = false }
        p.attach(d)
        p.startNow()
        p.offer(0) { SyntheticPose(GlyphView.SIDE).frame(0, squat(0.0)) }
        var sum: SessionSummary? = null
        p.end { sum = it }
        p.close()
        assertNotNull(sum)
    }

    // --- X3 ------------------------------------------------------------------------------------------

    private val set = CameraSet(reps = 8, flaggedReps = 1, activeSec = 40)

    @Test fun aHandedBackSetLandsOnTheEntryItWasFilmedFor() {
        val json = CameraSetCodec.encode(set, "squat")
        assertEquals(HandBack.Log(set), HandBack.of(json, filmedEntry = 4, currentEntry = 4, currentExerciseId = "squat"))
        // The same move later in the workout is another entry: not logged there, and said so.
        assertEquals(HandBack.MovedOn, HandBack.of(json, filmedEntry = 4, currentEntry = 7, currentExerciseId = "squat"))
        assertEquals(HandBack.MovedOn, HandBack.of(json, filmedEntry = 4, currentEntry = 5, currentExerciseId = "push_up"))
        // An older hand-back without the entry still matches by move.
        assertEquals(HandBack.Log(set), HandBack.of(json, filmedEntry = null, currentEntry = 9, currentExerciseId = "squat"))
        assertEquals(HandBack.None, HandBack.of(null, 4, 4, "squat"))
        assertEquals(HandBack.None, HandBack.of("{broken", 4, 4, "squat"))
    }

    // --- X5 ------------------------------------------------------------------------------------------

    @Test fun paddedRowsArePackedRowByRow() {
        val w = 3
        val h = 4
        val stride = w * 4 + 8
        // The last row stops short of a full stride, as camera buffers often do.
        val src = ByteBuffer.allocateDirect(stride * (h - 1) + w * 4)
        for (y in 0 until h) for (x in 0 until w * 4) src.put(y * stride + x, (y * 16 + x).toByte())
        for (y in 0 until h - 1) for (x in w * 4 until stride) src.put(y * stride + x, 0x7F)
        src.position(5)
        val dst = ByteBuffer.allocateDirect(w * 4 * h)
        repeat(2) {
            RgbaRows.pack(src, stride, w * 4, h, dst)
            assertEquals(0, dst.position())
            assertEquals(w * 4 * h, dst.limit())
            for (y in 0 until h) for (x in 0 until w * 4) assertEquals((y * 16 + x).toByte(), dst.get(y * w * 4 + x))
        }
        assertEquals("the camera's buffer is left as it was", 5, src.position())
    }

    // --- Angle pill ----------------------------------------------------------------------------------

    @Test fun thePillShowsTheAngleBehindTheCue() {
        val f = SyntheticPose(GlyphView.SIDE, farVisibility = 0.9f).frame(0, archetypePoses("squat")[1])
        val chest = CoachJoints.cueAngle(squatSpec, "KNEE", CueKey.CHEST_UP.cue, f, null)
        assertNotNull(chest)
        assertEquals("HIP", chest!!.label)
        assertEquals(PoseLandmark.LEFT_HIP, chest.triple.vertex)
        assertTrue(chest.degrees in 1.0..179.0)
        // A cue about the key angle itself, or about no angle: the key pill stays.
        assertNull(CoachJoints.cueAngle(squatSpec, "KNEE", CueKey.GO_LOWER.cue, f, null))
        assertNull(CoachJoints.cueAngle(squatSpec, "KNEE", CueKey.HEELS_DOWN.cue, f, null))
        assertNull(CoachJoints.cueAngle(squatSpec, "KNEE", CueKey.SLOW_DOWN.cue, f, null))
        assertNull(CoachJoints.cueAngle(squatSpec, "KNEE", Cue("x.unknown", "?", CueKey.CHEST_UP.priority), f, null))
        // The joint isn't seen: no pill for it.
        val dim = f.copy(landmarks = f.landmarks.mapIndexed { i, l -> if (i == PoseLandmark.LEFT_HIP) l.copy(visibility = 0.2f) else l })
        assertNull(CoachJoints.cueAngle(squatSpec, "KNEE", CueKey.CHEST_UP.cue, dim, null))
    }

    @Test fun theBackKneeCueShowsTheBackKnee() {
        val lunge = TestData.repo.exercise("lunge")?.camera ?: return
        val f = SyntheticPose(GlyphView.SIDE, farVisibility = 0.9f).frame(0, archetypePoses("lunge")[1])
        val a = CoachJoints.cueAngle(lunge, "KNEE", CueKey.BACK_KNEE_LOWER.cue, f, null)
        assertNotNull(a)
        assertEquals("KNEE", a!!.label)
        assertEquals(PoseLandmark.RIGHT_KNEE, a.triple.vertex)
    }

    // --- Landscape rail side -------------------------------------------------------------------------

    private fun at(x: Float) = PoseFrame(0, List(PoseLandmark.COUNT) { Landmark(x, 0.5f, visibility = 0.9f) }, 640, 480)

    @Test fun thePersonsSideChangesOnlyOnAClearMove() {
        assertTrue(SubjectSide.update(false, at(0.7f)))
        assertTrue("dead band keeps the side", SubjectSide.update(true, at(0.5f)))
        assertFalse(SubjectSide.update(true, at(0.3f)))
        assertFalse(SubjectSide.update(false, at(0.52f)))
        assertTrue("nobody seen: unchanged", SubjectSide.update(true, PoseFrame(0, emptyList(), 640, 480)))
    }

    // --- Speech engine -------------------------------------------------------------------------------

    private val google = VoicePicker.GOOGLE_ENGINE
    private val samsung = "com.samsung.SMT"

    @Test fun theUsersDefaultSpeechEngineIsRespected() {
        // The default engine has a voice: it speaks, even with Google's installed.
        assertFalse(EngineChoice.tryGoogle(ok = true, defaultEngine = samsung, defaultHasVoice = true, installed = listOf(samsung, google)))
        // No voice for the language in the default engine: try Google's, if installed.
        assertTrue(EngineChoice.tryGoogle(ok = true, defaultEngine = samsung, defaultHasVoice = false, installed = listOf(samsung, google)))
        assertFalse(EngineChoice.tryGoogle(ok = true, defaultEngine = samsung, defaultHasVoice = false, installed = listOf(samsung)))
        // Google's is the default already: nothing else to try.
        assertFalse(EngineChoice.tryGoogle(ok = true, defaultEngine = google, defaultHasVoice = false, installed = listOf(google)))
        // The default engine didn't start: Google's is worth a try.
        assertTrue(EngineChoice.tryGoogle(ok = false, defaultEngine = null, defaultHasVoice = false, installed = listOf(google)))
        // Google's is kept only when it has a voice; otherwise the default (English fallback) speaks.
        assertTrue(EngineChoice.keepGoogle(ok = true, hasVoice = true))
        assertFalse(EngineChoice.keepGoogle(ok = true, hasVoice = false))
        assertFalse(EngineChoice.keepGoogle(ok = false, hasVoice = true))
    }
}
