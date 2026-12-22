package app.klabs.kinetry.camera

import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.log.CameraSet
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.ui.TestData
import app.klabs.kinetry.ui.camera.CameraSetCodec
import app.klabs.kinetry.ui.camera.HandBack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.concurrent.Executor

/** rc2 tester: X2 (End waits for the detection in flight), X3 (hand-back by entry), X4 (Retry), X5 (row packing). */
class Cam2EdgesRc2Test {
    private var now = 0L
    private val direct = Executor { it.run() }
    private val squatSpec get() = TestData.repo.exercise("squat")!!.camera!!

    private class Held(private val p: CoachPipeline<PoseFrame>) : Landmarker<PoseFrame> {
        val pending = ArrayList<Pair<PoseFrame, Long>>()
        var closed = 0
        override fun detectAsync(input: PoseFrame, timestampMs: Long) { pending += input to timestampMs }
        fun fail() { pending.clear(); p.onError(IllegalStateException("gpu lost")) }
        override fun close() { closed++ }
    }

    private val frame = SyntheticPose(GlyphView.SIDE).frame(0, archetypePoses("squat")[0])

    // --- X2 ---------------------------------------------------------------------------------------

    @Test fun anErrorForTheDetectionInFlightEndsTheSetAtOnce() {
        val timers = ArrayList<() -> Unit>()
        val p = CoachPipeline<PoseFrame>(Coaches.session(squatSpec), direct, { now }, schedule = { _, b -> timers += b })
        val d = Held(p)
        p.attach(d)
        p.startNow()
        assertTrue(p.offer(0) { frame })
        var sum: SessionSummary? = null
        var calls = 0
        p.end { sum = it; calls++ }
        assertNull(sum)
        d.fail()
        assertNotNull("the error ends the set", sum)
        // The timer firing later doesn't end it twice.
        timers.forEach { it() }
        assertEquals(1, calls)
    }

    @Test fun endAfterTheBusyTimeoutDoesNotWait() {
        val p = CoachPipeline<PoseFrame>(Coaches.session(squatSpec), direct, { now }, schedule = { _, _ -> error("no wait expected") })
        p.attach(Held(p))
        p.startNow()
        assertTrue(p.offer(0) { frame })
        now = 700 // past the 600 ms busy timeout: the detection is presumed lost
        var sum: SessionSummary? = null
        p.end { sum = it }
        assertNotNull(sum)
    }

    @Test fun noFramesAreTakenOnceEndIsTapped() {
        val p = CoachPipeline<PoseFrame>(Coaches.session(squatSpec), direct, { now }, schedule = { _, _ -> })
        val d = Held(p)
        p.attach(d)
        p.startNow()
        p.end { }
        assertEquals(false, p.offer(100) { frame })
        assertTrue(d.pending.isEmpty())
    }

    // --- X3 ---------------------------------------------------------------------------------------

    private val set = CameraSet(reps = 6, flaggedReps = 0, activeSec = 30)

    @Test fun theSameEntryWithAnotherMoveIsMovedOn() {
        // The entry's move was swapped (alternative) while the coach was open.
        val json = CameraSetCodec.encode(set, "squat")
        assertEquals(HandBack.MovedOn, HandBack.of(json, filmedEntry = 2, currentEntry = 2, currentExerciseId = "goblet_squat"))
    }

    @Test fun aSetWithNoExerciseNameStillMatchesByEntry() {
        val old = CameraSetCodec.encode(set)
        assertEquals(HandBack.Log(set), HandBack.of(old, filmedEntry = 3, currentEntry = 3, currentExerciseId = "squat"))
        assertEquals(HandBack.MovedOn, HandBack.of(old, filmedEntry = 3, currentEntry = 4, currentExerciseId = "squat"))
        // The player has no current entry (it finished): not logged.
        assertEquals(HandBack.MovedOn, HandBack.of(CameraSetCodec.encode(set, "squat"), filmedEntry = 3, currentEntry = null, currentExerciseId = null))
    }

    // --- X4 ---------------------------------------------------------------------------------------

    @Test fun retryAfterGivingUpTriesAgainAndClosesNothingTwice() {
        val p = CoachPipeline<PoseFrame>(Coaches.session(squatSpec), direct, { now })
        var cpuWorks = false
        val made = ArrayList<Held>()
        var failed = 0
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.CPU), { _ ->
            if (!cpuWorks) throw IllegalStateException("model missing")
            Held(p).also { made += it }
        }, { now }, failed = { failed++ })
        s.start()
        assertEquals(1, failed)
        assertTrue(!s.running)
        cpuWorks = true
        s.start()
        assertTrue(s.running)
        assertEquals(1, made.size)
        assertEquals(0, made[0].closed)
        p.close()
        assertEquals(1, made[0].closed)
        // Retry after the screen closed: the new detector is closed at once, nothing runs.
        s.start()
        assertEquals(2, made.size)
        assertEquals(1, made[1].closed)
        assertTrue(!p.hasDetector)
    }

    // --- X5 ---------------------------------------------------------------------------------------

    @Test fun unpaddedRowsAndHeapBuffersPackToo() {
        val w = 2
        val h = 3
        val src = ByteBuffer.allocate(w * 4 * h)
        for (i in 0 until w * 4 * h) src.put(i, i.toByte())
        val dst = ByteBuffer.allocateDirect(w * 4 * h + 16)
        RgbaRows.pack(src, w * 4, w * 4, h, dst)
        assertEquals(w * 4 * h, dst.remaining())
        for (i in 0 until w * 4 * h) assertEquals(i.toByte(), dst.get(i))
    }

    @Test fun aTooSmallDestinationOrStrideIsRefused() {
        val src = ByteBuffer.allocateDirect(64)
        assertThrows { RgbaRows.pack(src, 8, 16, 2, ByteBuffer.allocateDirect(64)) }
        assertThrows { RgbaRows.pack(src, 16, 16, 4, ByteBuffer.allocateDirect(32)) }
    }

    private fun assertThrows(block: () -> Unit) {
        val ok = runCatching(block).isFailure
        assertTrue("expected a refusal", ok)
    }
}
