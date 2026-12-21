package app.klabs.kinetry.camera

import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.coach.FramingStatus
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.content.CameraSpec
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.FrameOps
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.run
import app.klabs.kinetry.ui.TestData
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import java.util.ArrayDeque
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * M3 tester: the camera frame path under abuse, with fake detectors. Out-of-order, duplicate and late
 * results, detector errors and stalls, a missing detector, a second person, a camera flip and a frame
 * converter that throws. Bugs are demonstrated by @Ignore'd tests (reason starts with "BUG").
 */
class CoachPipelineRobustnessTest {
    private var now = 0L
    private val direct = Executor { it.run() }

    /**
     * A LIVE_STREAM-like detector: like MediaPipe it refuses a timestamp that isn't after the last one,
     * and it answers only when told to ([answerAll], [answer]), in any order the test likes.
     */
    private class Manual(private val pipeline: CoachPipeline<PoseFrame>, private val strict: Boolean = true) : Landmarker<PoseFrame> {
        val pending = ArrayList<Pair<PoseFrame, Long>>()
        val timestamps = ArrayList<Long>()
        var closed = false
        var auto = false
        private var last = Long.MIN_VALUE

        override fun detectAsync(input: PoseFrame, timestampMs: Long) {
            check(!closed) { "detectAsync after close" }
            if (strict) require(timestampMs > last) { "Input timestamp must be monotonically increasing ($timestampMs after $last)" }
            last = timestampMs
            timestamps += timestampMs
            if (auto) pipeline.onResult(result(input, timestampMs)) else pending += input to timestampMs
        }

        fun answer(i: Int) {
            val (f, t) = pending.removeAt(i)
            pipeline.onResult(result(f, t))
        }

        fun answerAll() {
            while (pending.isNotEmpty()) answer(0)
        }

        override fun close() {
            closed = true
        }

        companion object {
            fun result(f: PoseFrame, t: Long) = PoseResult(t, f.landmarks, f.width, f.height, 20)
        }
    }

    private fun squatSpec(): CameraSpec = TestData.repo.exercise("squat")!!.camera!!

    private fun pipeline(spec: CameraSpec = squatSpec(), executor: Executor = direct) =
        CoachPipeline<PoseFrame>(Coaches.session(spec), executor, { now })

    private val period = 1500L
    private val squat = archetypePoses("squat").let { p -> { t: Double -> GlyphPose.lerp(p[0], p[1], t) } }

    private fun squatFrames(gen: SyntheticPose, start: Long, standMs: Long, reps: Int, depth: Double = 0.95, tailMs: Long = 1000): List<PoseFrame> =
        gen.run(start, standMs + reps * period + tailMs, { t ->
            val local = t - start - standMs
            if (local < 0 || local >= reps * period) squat(0.0) else squat(depth * cycle(local, period))
        })

    /** Offers each frame as the camera would and has the detector answer it at once. */
    private fun feed(p: CoachPipeline<PoseFrame>, frames: List<PoseFrame>) {
        for (f in frames) {
            now = f.timestampMs
            p.offer(f.timestampMs) { f }
        }
    }

    private fun events(p: CoachPipeline<PoseFrame>, block: () -> Unit): List<CoachEvent> = runBlocking {
        val out = mutableListOf<CoachEvent>()
        val job = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { p.events.collect { out += it } }
        block()
        job.cancel()
        out
    }

    private fun summaryOf(p: CoachPipeline<PoseFrame>): SessionSummary {
        var out: SessionSummary? = null
        p.end { out = it }
        return out!!
    }

    // --- Timestamps -------------------------------------------------------------------------------

    @Test fun aDetectorThatRefusesATimestampIsAnErrorNotACrash() {
        val p = pipeline()
        val d = Manual(p).apply { auto = true }
        p.attach(d)
        val f = SyntheticPose(GlyphView.SIDE).frame(0, squat(0.0))
        now = 100
        assertTrue(p.offer(100) { f.copy(timestampMs = 100) })
        // The same and an earlier timestamp: MediaPipe throws; the pipeline must swallow it.
        now = 101
        assertFalse(p.offer(100) { f.copy(timestampMs = 100) })
        assertNotNull(p.error.value)
        assertFalse(p.offer(50) { f.copy(timestampMs = 50) })
        // The busy gate was released by each failure, so the next good frame goes straight through.
        now = 102
        assertTrue(p.offer(133) { f.copy(timestampMs = 133) })
        assertEquals(listOf(100L, 133L), d.timestamps)
    }

    @Test fun duplicateResultsAreCountedOnce() {
        val p = pipeline()
        p.attach(Manual(p).apply { auto = true })
        p.startNow()
        val frames = squatFrames(SyntheticPose(GlyphView.SIDE), 0, 1000, 3)
        val ev = events(p) {
            for (f in frames) {
                now = f.timestampMs
                // The detector's callback fires twice for every frame.
                p.onResult(Manual.result(f, f.timestampMs))
                p.onResult(Manual.result(f, f.timestampMs))
            }
        }
        assertEquals(listOf(1, 2, 3), ev.filterIsInstance<CoachEvent.Rep>().map { it.reps })
        assertEquals(3, summaryOf(p).reps)
    }

    @Test fun lateResultsWhileLiveDoNotChangeTheCount() {
        val p = pipeline()
        p.attach(Manual(p).apply { auto = true })
        p.startNow()
        val frames = squatFrames(SyntheticPose(GlyphView.SIDE, jitterPx = 1.0), 0, 1000, 4)
        val ev = events(p) {
            // Every 5th result arrives again 3 frames late (after newer ones).
            val late = ArrayDeque<PoseFrame>()
            for ((i, f) in frames.withIndex()) {
                now = f.timestampMs
                p.onResult(Manual.result(f, f.timestampMs))
                if (i % 5 == 0) late.addLast(f)
                if (late.size > 0 && i % 5 == 3) late.pollFirst()?.let { p.onResult(Manual.result(it, it.timestampMs)) }
            }
        }
        assertEquals(listOf(1, 2, 3, 4), ev.filterIsInstance<CoachEvent.Rep>().map { it.reps })
        assertEquals(0, ev.filterIsInstance<CoachEvent.NoRep>().size)
        assertEquals(4, summaryOf(p).reps)
    }

    @Ignore("BUG (low): a late result during the countdown makes the 3-2-1 jump back up (SetupGate has no stale-frame check); MediaPipe answers in order, so only a misbehaving detector triggers it")
    @Test fun lateResultsDuringTheCountdownNeverCountItBackUp() {
        val p = pipeline()
        p.attach(Manual(p).apply { auto = true })
        val gen = SyntheticPose(GlyphView.SIDE)
        val frames = gen.run(0, 5000, { squat(0.0) })
        val ev = events(p) {
            for ((i, f) in frames.withIndex()) {
                now = f.timestampMs
                p.onResult(Manual.result(f, f.timestampMs))
                // A result 1.2 s old turns up now and then.
                if (i % 20 == 0 && i > 40) frames[i - 36].let { p.onResult(Manual.result(it, it.timestampMs)) }
            }
        }
        val countdown = ev.filterIsInstance<CoachEvent.Countdown>().map { it.n }
        assertEquals(listOf(3, 2, 1), countdown)
        assertEquals(1, ev.count { it == CoachEvent.Started })
    }

    @Test fun aResultFarOlderThanTheLastIsNotTakenAsANewSet() {
        // FrameTime treats a timestamp > 10 s behind as a clock restart. A result that old must not
        // wipe the count or the set's length.
        val p = pipeline()
        p.attach(Manual(p).apply { auto = true })
        p.startNow()
        val gen = SyntheticPose(GlyphView.SIDE)
        val first = squatFrames(gen, 0, 1000, 2, tailMs = 12_000)
        feed(p, first)
        val before = p.feed.value.state!!
        now += 33
        p.onResult(Manual.result(first.first(), first.first().timestampMs))
        val after = p.feed.value.state!!
        assertEquals(before.reps, after.reps)
        val sum = summaryOf(p)
        assertEquals(2, sum.reps)
        assertTrue("total ${sum.totalSeconds}", sum.totalSeconds >= 14.0)
    }

    // --- After the end / close ----------------------------------------------------------------------

    @Test fun resultsAfterEndOrCloseAreIgnoredQuietly() {
        val p = pipeline()
        val d = Manual(p)
        p.attach(d)
        p.startNow()
        val frames = squatFrames(SyntheticPose(GlyphView.SIDE), 0, 1000, 2)
        for (f in frames) {
            now = f.timestampMs
            p.offer(f.timestampMs) { f }
            d.answerAll()
        }
        // One more frame handed over, answered only after End.
        val extra = squatFrames(SyntheticPose(GlyphView.SIDE), frames.last().timestampMs + 33, 0, 1)
        now = extra.first().timestampMs
        assertTrue(p.offer(now) { extra.first() })
        val sum = summaryOf(p)
        d.answerAll()
        for (f in extra.drop(1)) p.onResult(Manual.result(f, f.timestampMs))
        assertEquals(2, sum.reps)
        assertEquals(CoachPhase.ENDED, p.feed.value.phase)
        assertEquals(2, p.feed.value.state!!.reps)
        p.close()
        assertTrue(d.closed)
        // After close: results, errors and offers are all harmless.
        p.onResult(Manual.result(extra.last(), extra.last().timestampMs + 1000))
        p.onError(IllegalStateException("graph closed"))
        assertFalse(p.offer(999_999) { error("must not convert after close") })
        assertEquals(CoachPhase.ENDED, p.feed.value.phase)
        // The screen shows its error page only while there's no picture; after a set there is one.
        assertNotNull(p.feed.value.pose)
    }

    @Test fun framesQueuedBeforeEndStillCountButNotAfter() {
        val queue = ArrayDeque<Runnable>()
        val p = pipeline(executor = Executor { queue.addLast(it) })
        p.attach(Manual(p).apply { auto = true })
        p.startNow()
        val frames = squatFrames(SyntheticPose(GlyphView.SIDE), 0, 1000, 3)
        val split = frames.size - 30
        for (f in frames.take(split)) {
            now = f.timestampMs
            p.offer(f.timestampMs) { f }
        }
        // Nothing has run yet: everything sits on the coach thread's queue. End is queued behind it.
        var sum: SessionSummary? = null
        p.end { sum = it }
        for (f in frames.drop(split)) p.onResult(Manual.result(f, f.timestampMs))
        while (queue.isNotEmpty()) queue.pollFirst().run()
        assertEquals(3, sum!!.reps)
    }

    @Test fun aResultAfterTheCoachThreadStoppedDoesNotThrow() {
        val worker = Executors.newSingleThreadExecutor()
        val p = pipeline(executor = worker)
        worker.shutdown()
        val f = SyntheticPose(GlyphView.SIDE).frame(0, squat(0.0))
        p.onResult(Manual.result(f, 0))
        p.startNow()
        p.end { }
    }

    // --- Detector problems ------------------------------------------------------------------------

    @Test fun noDetectorMeansNoFramesAndNoConversion() {
        // The landmarker failed to start (attach never called).
        val p = pipeline()
        repeat(10) { i ->
            now = i * 33L
            assertFalse(p.offer(now) { error("must not convert without a detector") })
        }
        assertEquals(0, p.offered)
        assertEquals(CoachPhase.SETUP, p.feed.value.phase)
        assertNull(p.feed.value.pose)
    }

    @Test fun anErrorReleasesTheBusyGateAndCountingGoesOn() {
        val p = pipeline()
        val d = Manual(p)
        p.attach(d)
        p.startNow()
        val frames = squatFrames(SyntheticPose(GlyphView.SIDE), 0, 1000, 3)
        for ((i, f) in frames.withIndex()) {
            now = f.timestampMs
            if (!p.offer(f.timestampMs) { f }) continue
            if (i % 17 == 5) {
                // The detector fails this frame instead of answering it.
                d.pending.clear()
                p.onError(RuntimeException("frame $i failed"))
            } else {
                d.answerAll()
            }
        }
        // No frame was dropped by a busy gate left closed after an error.
        assertEquals(0, p.dropped)
        assertNotNull(p.error.value)
        assertEquals(3, summaryOf(p).reps)
    }

    @Test fun malformedResultsAreDroppedNotThrown() {
        val p = pipeline()
        p.attach(Manual(p).apply { auto = true })
        val good = SyntheticPose(GlyphView.SIDE).frame(0, squat(0.0))
        now = 0
        // A zero-sized image and a partial landmark list.
        p.onResult(PoseResult(0, good.landmarks, 0, 0, 10))
        p.onResult(PoseResult(10, good.landmarks.take(20), 640, 480, 10))
        // The partial list reads as nobody there.
        assertEquals(0, p.feed.value.segments)
        now = 100
        p.onResult(PoseResult(20, good.landmarks, 1280, 720, 10))
        assertEquals(5, p.feed.value.segments)
    }

    @Ignore("BUG: CoachPipeline.offer lets an exception from make() (the frame conversion) escape; in PoseAnalyzer that is an uncaught exception on the CameraX analysis thread")
    @Test fun aFrameConversionThatThrowsIsAnErrorNotACrash() {
        val p = pipeline()
        p.attach(Manual(p).apply { auto = true })
        now = 0
        val ok = runCatching { p.offer(0) { throw IllegalStateException("unsupported image format") } }
        assertTrue("offer threw ${ok.exceptionOrNull()}", ok.isSuccess)
        assertFalse(ok.getOrThrow())
        // And the camera keeps going.
        assertTrue(p.offer(33) { SyntheticPose(GlyphView.SIDE).frame(33, squat(0.0)) })
    }

    // --- People ---------------------------------------------------------------------------------

    @Test fun nobodyThenSomebodyStartsTheCountdownAndCounts() {
        val p = pipeline()
        p.attach(Manual(p).apply { auto = true })
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0)
        val empty = (0 until 60).map { gen.empty(it * 33L) }
        val ev = events(p) {
            feed(p, empty)
            assertEquals(FramingStatus.NO_PERSON, p.feed.value.framing)
            assertEquals(0, p.feed.value.segments)
            assertEquals(CoachPhase.SETUP, p.feed.value.phase)
            feed(p, squatFrames(gen, 2000, 5000, 3))
        }
        assertEquals(listOf(3, 2, 1), ev.filterIsInstance<CoachEvent.Countdown>().map { it.n })
        assertEquals(listOf(1, 2, 3), ev.filterIsInstance<CoachEvent.Rep>().map { it.reps })
        assertEquals(5, p.feed.value.segments)
    }

    @Test fun aBystanderPickedUpForSingleFramesAddsNoReps() {
        // numPoses = 1, but the detector jumps to someone else for a frame now and then: a person
        // standing further back, off to the side, while the user does 4 clean reps.
        val p = pipeline()
        p.attach(Manual(p).apply { auto = true })
        p.startNow()
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0)
        val user = squatFrames(gen, 0, 1000, 4)
        val other = SyntheticPose(GlyphView.SIDE, seed = 99)
        val mixed = user.mapIndexed { i, f ->
            if (i % 23 == 11) FrameOps.shift(FrameOps.scale(other.frame(f.timestampMs, archetypePoses("squat")[1]), 0.7), 0.25, 0.0) else f
        }
        val ev = events(p) { feed(p, mixed) }
        assertEquals(listOf(1, 2, 3, 4), ev.filterIsInstance<CoachEvent.Rep>().map { it.reps })
        assertEquals(0, ev.filterIsInstance<CoachEvent.NoRep>().size)
    }

    @Test fun twoPeopleSwappingEveryFewFramesNeverOvercount() {
        // The detector flips between the user (3 reps) and a person standing still every 4 frames.
        val p = pipeline()
        p.attach(Manual(p).apply { auto = true })
        p.startNow()
        val gen = SyntheticPose(GlyphView.SIDE)
        val user = squatFrames(gen, 0, 1000, 3)
        val mixed = user.mapIndexed { i, f -> if ((i / 4) % 2 == 1) FrameOps.shift(gen.frame(f.timestampMs, squat(0.0)), 0.2, 0.0) else f }
        feed(p, mixed)
        val sum = summaryOf(p)
        assertTrue("counted ${sum.reps} reps for 3 done", sum.reps <= 3)
    }

    // --- Stalls and flips -------------------------------------------------------------------------

    @Test fun aLongDetectorStallThenResumeKeepsTheCount() {
        val p = pipeline()
        val d = Manual(p)
        p.attach(d)
        p.startNow()
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0)
        val before = squatFrames(gen, 0, 1000, 2)
        for (f in before) { now = f.timestampMs; p.offer(f.timestampMs) { f }; d.answerAll() }
        // The detector takes one frame and goes quiet for 5 s; the user stands still meanwhile.
        val stallStart = before.last().timestampMs + 33
        val stall = gen.run(stallStart, 5000, { squat(0.0) })
        for (f in stall) { now = f.timestampMs; p.offer(f.timestampMs) { f } }
        // The busy timeout let new frames through, so the detector holds several now; it never answers them.
        assertTrue("dropped ${p.dropped}", p.dropped > 0)
        d.pending.clear()
        val after = squatFrames(gen, stall.last().timestampMs + 33, 500, 3)
        val ev = events(p) { for (f in after) { now = f.timestampMs; p.offer(f.timestampMs) { f }; d.answerAll() } }
        assertEquals(listOf(3, 4, 5), ev.filterIsInstance<CoachEvent.Rep>().map { it.reps })
        assertEquals(0, ev.filterIsInstance<CoachEvent.NoRep>().size)
        assertEquals(5, summaryOf(p).reps)
    }

    @Test fun flippingTheCameraMidSetKeepsTheCountAndDoesNotRestart() {
        // Back camera, left side to the phone; the flip takes ~800 ms; then the front camera sees the
        // user's other side (turned round), and they carry on.
        val p = pipeline()
        p.attach(Manual(p).apply { auto = true })
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0)
        val first = squatFrames(gen, 0, 5000, 2)
        val second = squatFrames(gen, first.last().timestampMs + 800, 500, 2).map(FrameOps::turnAround)
        val ev = events(p) { feed(p, first); feed(p, second) }
        assertEquals(1, ev.count { it == CoachEvent.Started })
        assertEquals(listOf(3, 2, 1), ev.filterIsInstance<CoachEvent.Countdown>().map { it.n })
        assertEquals(listOf(1, 2, 3, 4), ev.filterIsInstance<CoachEvent.Rep>().map { it.reps })
        assertEquals(CoachPhase.LIVE, p.feed.value.phase)
        assertEquals(4, summaryOf(p).reps)
    }

    @Test fun startNowDuringTheCountdownStartsOnceAndStopsTheCountdown() {
        val p = pipeline()
        p.attach(Manual(p).apply { auto = true })
        val gen = SyntheticPose(GlyphView.SIDE)
        val ev = events(p) {
            feed(p, gen.run(0, 2000, { squat(0.0) }))
            assertEquals(CoachPhase.COUNTDOWN, p.feed.value.phase)
            p.startNow()
            p.startNow()
            feed(p, squatFrames(gen, 2033, 500, 2))
        }
        assertEquals(1, ev.count { it == CoachEvent.Started })
        val afterStart = ev.dropWhile { it != CoachEvent.Started }
        assertTrue(afterStart.none { it is CoachEvent.Countdown })
        assertEquals(listOf(1, 2), ev.filterIsInstance<CoachEvent.Rep>().map { it.reps })
    }
}
