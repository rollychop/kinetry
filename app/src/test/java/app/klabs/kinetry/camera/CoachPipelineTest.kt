package app.klabs.kinetry.camera

import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.coach.FramingStatus
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.run
import app.klabs.kinetry.ui.TestData
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The camera frame path with a fake landmarker: recorded synthetic frames go through the busy gate,
 * the detector callback, setup, the countdown and the coach, and come out as published states, events
 * and the summary.
 */
class CoachPipelineTest {
    private var now = 0L
    private val direct = Executor { it.run() }

    /** Answers every frame at once with the landmarks it was given (a perfect detector). */
    private class Echo(private val pipeline: CoachPipeline<PoseFrame>, private val inferenceMs: Long = 25) : Landmarker<PoseFrame> {
        var held: Pair<PoseFrame, Long>? = null
        var hold = false
        var closed = false
        override fun detectAsync(input: PoseFrame, timestampMs: Long) {
            if (hold) held = input to timestampMs
            else pipeline.onResult(PoseResult(timestampMs, input.landmarks, input.width, input.height, inferenceMs))
        }
        fun release() {
            val (f, t) = held ?: return
            held = null
            pipeline.onResult(PoseResult(t, f.landmarks, f.width, f.height, inferenceMs))
        }
        override fun close() { closed = true }
    }

    private fun squatSpec() = TestData.repo.exercise("squat")!!.camera!!

    private fun pipeline(spec: app.klabs.kinetry.core.content.CameraSpec = squatSpec(), executor: Executor = direct, publishMs: Long = 33) =
        CoachPipeline<PoseFrame>(Coaches.session(spec), executor, { now }, minPublishMs = publishMs)

    private val period = 1500L
    private val squat = archetypePoses("squat").let { p -> { t: Double -> GlyphPose.lerp(p[0], p[1], t) } }

    /** Standing [standMs], then [reps] reps to [depth], then standing again; at 30 fps. */
    private fun squatFrames(gen: SyntheticPose, standMs: Long, reps: Int, depth: Double, start: Long = 0): List<PoseFrame> =
        gen.run(start, standMs + reps * period + 1000, { t ->
            val local = t - start - standMs
            if (local < 0 || local >= reps * period) squat(0.0) else squat(depth * cycle(local, period))
        })

    /** Feeds [frames] through the pipeline as a camera would (one offer per frame), the clock following. */
    private fun feed(p: CoachPipeline<PoseFrame>, frames: List<PoseFrame>) {
        for (f in frames) {
            now = f.timestampMs
            p.offer(f.timestampMs) { f }
        }
    }

    private fun summaryOf(p: CoachPipeline<PoseFrame>): SessionSummary {
        var out: SessionSummary? = null
        p.end { out = it }
        assertNotNull(out)
        return out!!
    }

    @Test fun setupCountsDownThenCountsReps() = runBlocking {
        val p = pipeline()
        p.attach(Echo(p))
        val events = mutableListOf<CoachEvent>()
        val job = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { p.events.collect { events += it } }
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0)
        // 1 s framed + 3 s countdown + a beat to settle, then 5 reps.
        feed(p, squatFrames(gen, standMs = 5000, reps = 5, depth = 0.95))
        job.cancel()
        val countdown = events.filterIsInstance<CoachEvent.Countdown>().map { it.n }
        assertEquals(listOf(3, 2, 1), countdown)
        assertEquals(1, events.count { it == CoachEvent.Started })
        assertEquals(listOf(1, 2, 3, 4, 5), events.filterIsInstance<CoachEvent.Rep>().map { it.reps })
        val feedNow = p.feed.value
        assertEquals(CoachPhase.LIVE, feedNow.phase)
        assertEquals(5, feedNow.state!!.reps)
        assertEquals(5, feedNow.segments)
        assertEquals(FramingStatus.OK, feedNow.framing)
        val sum = summaryOf(p)
        assertEquals(5, sum.reps)
        assertEquals(0, sum.noReps)
        assertEquals(CoachPhase.ENDED, p.feed.value.phase)
    }

    @Test fun nothingCountsBeforeTheCountdownEnds() {
        val p = pipeline()
        p.attach(Echo(p))
        val gen = SyntheticPose(GlyphView.SIDE)
        // Squatting from the first frame: 1 s framed + 3 s countdown cover the first reps.
        feed(p, squatFrames(gen, standMs = 0, reps = 2, depth = 0.95))
        assertTrue(p.feed.value.phase != CoachPhase.LIVE || p.feed.value.state!!.reps == 0)
    }

    @Test fun shallowRepsAreFlaggedWithTheDepthCue() = runBlocking {
        val p = pipeline()
        p.attach(Echo(p))
        val events = mutableListOf<CoachEvent>()
        val job = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { p.events.collect { events += it } }
        p.startNow()
        feed(p, squatFrames(SyntheticPose(GlyphView.SIDE), standMs = 1000, reps = 3, depth = 0.6))
        job.cancel()
        assertEquals(3, events.filterIsInstance<CoachEvent.NoRep>().size)
        val spoken = events.filterIsInstance<CoachEvent.Speak>().map { it.cue.key }
        assertTrue("spoke $spoken", CueKey.GO_LOWER.key in spoken)
        val sum = summaryOf(p)
        assertEquals(0, sum.reps)
        assertEquals(3, sum.noReps)
        assertEquals(CueKey.GO_LOWER.key, sum.mostFrequentCue?.key)
        // The logged set keeps the attempts' angle trace.
        val set = app.klabs.kinetry.core.log.CameraLog.fromSummary(sum, isHold = false)
        assertEquals(3, app.klabs.kinetry.core.log.CameraLog.parseTrace(set.angleTraceJson).count { !it.ok })
    }

    @Test fun publishingIsThrottledButEveryRepIsAnEvent() = runBlocking {
        val p = pipeline(publishMs = 100)
        p.attach(Echo(p))
        p.startNow()
        val published = mutableListOf<CoachFeed>()
        val events = mutableListOf<CoachEvent>()
        val a = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { p.feed.collect { published += it } }
        val b = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { p.events.collect { events += it } }
        val frames = squatFrames(SyntheticPose(GlyphView.SIDE), standMs = 1000, reps = 4, depth = 0.95)
        feed(p, frames)
        a.cancel(); b.cancel()
        // 30 fps in, at most ~10 a second out (plus the moments that publish at once).
        assertTrue("published ${published.size} for ${frames.size} frames", published.size < frames.size / 2)
        assertEquals(4, events.filterIsInstance<CoachEvent.Rep>().size)
        // Every rep count shows up in a published state.
        assertEquals((0..4).toList(), published.mapNotNull { it.state?.reps }.distinct().sorted())
    }

    @Test fun framesArrivingWhileBusyAreDropped() {
        val p = pipeline()
        val echo = Echo(p).apply { hold = true }
        p.attach(echo)
        val f = SyntheticPose(GlyphView.SIDE).frame(0, squat(0.0))
        now = 0
        assertTrue(p.offer(0) { f })
        now = 33
        assertFalse(p.offer(33) { f.copy(timestampMs = 33) })
        now = 66
        assertFalse(p.offer(66) { error("must not convert a dropped frame") })
        assertEquals(2, p.dropped)
        echo.release()
        now = 100
        assertTrue(p.offer(100) { f.copy(timestampMs = 100) })
        assertEquals(2, p.offered)
    }

    @Test fun aLostResultDoesNotBlockForever() {
        val p = pipeline()
        val echo = Echo(p).apply { hold = true }
        p.attach(echo)
        val f = SyntheticPose(GlyphView.SIDE).frame(0, squat(0.0))
        now = 0
        assertTrue(p.offer(0) { f })
        echo.held = null // the detector never answers
        now = 300
        assertFalse(p.offer(300) { f })
        now = 700
        assertTrue(p.offer(700) { f.copy(timestampMs = 700) })
    }

    @Test fun inferenceTimeAndFpsAreMeasured() {
        val p = pipeline()
        p.attach(Echo(p, inferenceMs = 40))
        feed(p, SyntheticPose(GlyphView.SIDE).run(0, 2000, { squat(0.0) }))
        val f = p.feed.value
        assertEquals(40f, f.inferenceMs, 0.5f)
        assertTrue("fps ${f.fps}", f.fps in 25f..35f)
    }

    @Test fun noPersonShowsStepIntoView() {
        val p = pipeline()
        p.attach(Echo(p))
        val gen = SyntheticPose(GlyphView.SIDE)
        feed(p, (0 until 30).map { gen.empty(it * 33L) })
        assertEquals(FramingStatus.NO_PERSON, p.feed.value.framing)
        assertEquals(0, p.feed.value.segments)
        assertEquals(CoachPhase.SETUP, p.feed.value.phase)
    }

    @Test fun endIgnoresLaterFramesAndClosesTheDetector() {
        val p = pipeline()
        val echo = Echo(p)
        p.attach(echo)
        p.startNow()
        val frames = squatFrames(SyntheticPose(GlyphView.SIDE), standMs = 1000, reps = 2, depth = 0.95)
        feed(p, frames)
        val sum = summaryOf(p)
        assertEquals(2, sum.reps)
        assertFalse(p.offer(99_999) { frames.first() })
        p.close()
        assertTrue(echo.closed)
    }

    @Test fun coachRunsOnTheOneWorkerThread() {
        val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "coach-test") }
        val threads = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        val tracking = Executor { r -> worker.execute { threads += Thread.currentThread().name; r.run() } }
        val p = pipeline(executor = tracking)
        p.attach(Echo(p))
        p.startNow()
        val frames = squatFrames(SyntheticPose(GlyphView.SIDE), standMs = 1000, reps = 3, depth = 0.95)
        // Frames offered from another thread, as CameraX's analyzer and MediaPipe's callback would.
        val camera = Thread {
            for (f in frames) {
                now = f.timestampMs
                p.offer(f.timestampMs) { f }
            }
        }
        camera.start(); camera.join()
        var sum: SessionSummary? = null
        p.end { sum = it }
        worker.shutdown()
        assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS))
        assertEquals(setOf("coach-test"), threads.toSet())
        assertEquals(3, sum!!.reps)
    }

    @Test fun oneSidedHoldSaysSwitchSides() = runBlocking {
        val spec = TestData.repo.exercise("tree_pose")!!.camera!!
        val p = CoachPipeline<PoseFrame>(Coaches.session(spec), direct, { now }, oneSided = true, holdTargetSec = 3)
        p.attach(Echo(p))
        val events = mutableListOf<CoachEvent>()
        val job = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { p.events.collect { events += it } }
        p.startNow()
        val tree = archetypePoses("tree")[1]
        feed(p, SyntheticPose(GlyphView.FRONT).run(0, 5000, { tree }))
        job.cancel()
        assertEquals(1, events.count { it == CoachEvent.SwitchSides })
        assertTrue(events.filterIsInstance<CoachEvent.Speak>().any { it.cue.key == CoachPipeline.SWITCH_SIDES.key })
        val sum = summaryOf(p)
        assertTrue("held ${sum.holdSeconds}", sum.holdSeconds >= 3.0)
    }
}
