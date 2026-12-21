package app.klabs.kinetry.camera

import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.glyph.Archetypes
import app.klabs.kinetry.core.glyph.GlyphPoint
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.log.CameraLog
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.at
import app.klabs.kinetry.ui.TestData
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

/**
 * M3 tester: every camera exercise end to end through the real frame path (busy gate → detector
 * callback → setup → 3-2-1 → coach → summary → logged set), with landmark noise of 1% of the image
 * height (≈ 7 px at 720p, MediaPipe lite's typical jitter) at 30 fps. Setup is not skipped: the user
 * gets into the start position and the gate starts the count.
 */
class CoachPipelineEndToEndTest {
    private var now = 0L
    private val direct = Executor { it.run() }
    private val noise = 0.01

    /** Answers every frame at once with its own landmarks. */
    private class Echo(private val p: CoachPipeline<PoseFrame>) : Landmarker<PoseFrame> {
        override fun detectAsync(input: PoseFrame, timestampMs: Long) =
            p.onResult(PoseResult(timestampMs, input.landmarks, input.width, input.height, 30))
        override fun close() = Unit
    }

    private class Run(val summary: SessionSummary, val events: List<CoachEvent>, val isHold: Boolean)

    /** 5 s in the start pose (1 s framed + 3 s countdown + a beat), then [move] from 5 s for [moveMs], then 1 s still. */
    private fun run(
        exerciseId: String, view: GlyphView, start: GlyphPose, moveMs: Long, level: Pair<GlyphPoint, GlyphPoint>? = null,
        farVisibility: Float = 0.4f, seed: Int = 5, oneSided: Boolean = false, move: (Long) -> GlyphPose,
    ): Run = runBlocking {
        val spec = TestData.repo.exercise(exerciseId)!!.camera!!
        val p = CoachPipeline<PoseFrame>(Coaches.session(spec), direct, { now }, oneSided = oneSided, holdTargetSec = 30)
        p.attach(Echo(p))
        val gen = SyntheticPose(view, seed = seed, farVisibility = farVisibility)
        val frames = gen.at(30, 0, 5000 + moveMs + 1000, jitterFrac = noise, level = level) { t ->
            val local = t - 5000
            if (local < 0 || local >= moveMs) start else move(local)
        }
        val events = mutableListOf<CoachEvent>()
        val job = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { p.events.collect { events += it } }
        for (f in frames) {
            now = f.timestampMs
            p.offer(f.timestampMs) { f }
        }
        job.cancel()
        assertEquals("$exerciseId: the gate should have started the set", 1, events.count { it == CoachEvent.Started })
        var out: SessionSummary? = null
        p.end { out = it }
        Run(out!!, events, spec.kind == CameraKind.HOLD)
    }

    private fun assertReps(id: String, r: Run, expected: Int) {
        val s = r.summary
        assertEquals("$id reps (no-reps ${s.noRepsByReason}, cue ${s.mostFrequentCue})", expected, s.reps)
        assertEquals("$id no-reps ${s.noRepsByReason}", 0, s.noReps)
        assertEquals((1..expected).toList(), r.events.filterIsInstance<CoachEvent.Rep>().map { it.reps })
        // What gets logged.
        val set = CameraLog.fromSummary(s, isHold = false)
        assertEquals(expected, set.reps)
        assertEquals(0, set.flaggedReps)
        assertEquals(null, set.holdSec)
        assertTrue(CameraLog.hasWork(set))
        val trace = CameraLog.parseTrace(set.angleTraceJson)
        assertEquals(expected, trace.size)
        assertTrue(trace.all { it.ok && it.min <= it.max })
    }

    private fun assertHeld(id: String, r: Run, minSec: Double) {
        val s = r.summary
        assertTrue("$id held ${s.holdSeconds} s, top cue ${s.mostFrequentCue}", s.holdSeconds >= minSec)
        val set = CameraLog.fromSummary(s, isHold = true)
        assertTrue("$id logged ${set.holdSec}", (set.holdSec ?: 0) >= minSec.toInt())
        assertEquals(0, set.reps)
        assertEquals("[]", set.angleTraceJson)
    }

    private fun lerp(a: GlyphPose, b: GlyphPose) = { t: Double -> GlyphPose.lerp(a, b, t) }

    // --- Reps ---------------------------------------------------------------------------------------

    @Test fun squat() {
        val sq = archetypePoses("squat").let { lerp(it[0], it[1]) }
        assertReps("squat", run("squat", GlyphView.SIDE, sq(0.0), 5 * 1500L) { sq(0.95 * cycle(it, 1500)) }, 5)
    }

    @Test fun pushUp() {
        val pu = archetypePoses("push_up").let { lerp(it[0], it[1]) }
        assertReps("push_up", run("push_up", GlyphView.SIDE, pu(0.0), 4 * 1500L) { pu(0.95 * cycle(it, 1500)) }, 4)
    }

    @Test fun kneePushUp() {
        val pu = archetypePoses("push_up").let { lerp(it[0], it[1]) }
        assertReps("knee_push_up", run("knee_push_up", GlyphView.SIDE, pu(0.0), 4 * 1500L) { pu(0.95 * cycle(it, 1500)) }, 4)
    }

    @Test fun lungeBothLegs() {
        val (stand, bottomL) = archetypePoses("lunge")
        val bottomR = bottomL.copy(lHip = bottomL.rHip, lKnee = bottomL.rKnee, rHip = bottomL.lHip, rKnee = bottomL.lKnee)
        val r = run("lunge", GlyphView.SIDE, stand, 6 * 1500L, farVisibility = 0.9f) { t ->
            GlyphPose.lerp(stand, if ((t / 1500) % 2 == 0L) bottomL else bottomR, 0.95 * cycle(t, 1500))
        }
        assertReps("lunge", r, 6)
        assertEquals(3, r.summary.repsBySide.values.min())
    }

    @Test fun gluteBridge() {
        val br = archetypePoses("bridge").let { lerp(it[0], it[1]) }
        assertReps("glute_bridge", run("glute_bridge", GlyphView.SIDE, br(0.0), 4 * 1500L) { br(cycle(it, 1500)) }, 4)
    }

    @Test fun jumpingJack() {
        val j = archetypePoses("jump_jack").let { lerp(it[0], it[1]) }
        assertReps("jumping_jack", run("jumping_jack", GlyphView.FRONT, j(0.0), 8 * 900L) { j(cycle(it, 900)) }, 8)
    }

    @Test fun lowImpactJack() {
        val (closed, open) = archetypePoses("jump_jack")
        val armsOnly = lerp(closed, open.copy(lHip = 4.0, rHip = 4.0, lift = 0.0))
        assertReps("low_impact_jack", run("low_impact_jack", GlyphView.FRONT, closed, 6 * 1200L) { armsOnly(cycle(it, 1200)) }, 6)
    }

    @Test fun shallowSquatsAreFlaggedNotCounted() {
        val sq = archetypePoses("squat").let { lerp(it[0], it[1]) }
        val r = run("squat", GlyphView.SIDE, sq(0.0), 4 * 1500L) { sq(0.6 * cycle(it, 1500)) }
        assertEquals(0, r.summary.reps)
        assertEquals(4, r.summary.noReps)
        assertEquals(CueKey.GO_LOWER.key, r.summary.mostFrequentCue?.key)
        val set = CameraLog.fromSummary(r.summary, isHold = false)
        assertEquals(4, set.flaggedReps)
        assertTrue("flagged-only set is still worth logging", CameraLog.hasWork(set))
    }

    // --- Holds ----------------------------------------------------------------------------------------

    @Test fun forearmPlank() {
        val plank = GlyphPose.sym(torso = 77.0, shoulder = 77.0, elbow = 90.0)
        val r = run("plank", GlyphView.SIDE, plank, 10_000, level = GlyphPoint.L_ELBOW to GlyphPoint.L_ANKLE) { plank }
        assertHeld("plank", r, 9.0)
    }

    @Test fun highPlank() {
        val high = archetypePoses("push_up")[0]
        assertHeld("plank_pose", run("plank_pose", GlyphView.SIDE, high, 10_000) { high }, 9.0)
    }

    /** Cobra is left out, as in core's HoldCoachSyntheticTest: a rigid stick spine can't reach its targets. */
    private val yoga = listOf("mountain_pose", "tree_pose", "warrior_2", "chair_pose", "triangle_pose", "goddess_pose", "downward_dog")

    @Test fun everyYogaHoldThroughThePipeline() {
        val failures = mutableListOf<String>()
        for (id in yoga) {
            val e = TestData.repo.exercise(id)!!
            val spec = e.camera!!
            val view = if (spec.view == CameraView.FRONT) GlyphView.FRONT else GlyphView.SIDE
            val pose = Archetypes.forRef(e.glyph)!!.poses.last()
            val oneSided = e.sides && spec.view == CameraView.FRONT
            val r = runCatching { run(id, view, pose, 10_000, oneSided = oneSided) { pose } }
            val held = r.getOrNull()?.summary?.holdSeconds
            if (held == null || held < 8.0) failures += "$id held $held s (top cue ${r.getOrNull()?.summary?.mostFrequentCue?.text}; ${r.exceptionOrNull()?.message ?: ""})"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun oneSidedYogaDoneBothSidesLogsTheShorterSide() {
        val e = TestData.repo.exercise("tree_pose")!!
        val pose = Archetypes.forRef(e.glyph)!!.poses.last()
        // 8 s on the right leg, a 2 s change-over standing, then 6 s on the left leg.
        val stand = archetypePoses("stand")[0]
        val r = run("tree_pose", GlyphView.FRONT, pose, 16_000, oneSided = true) { t ->
            when {
                t < 8000 -> pose
                t < 10_000 -> stand
                else -> pose.mirrored()
            }
        }
        val bySide = r.summary.holdSecondsBySide
        assertEquals("sides $bySide", 2, bySide.size)
        val set = CameraLog.fromSummary(r.summary, isHold = true)
        val shorter = bySide.values.min().toInt()
        assertEquals(shorter, set.holdSec)
        assertTrue("shorter side $shorter", shorter in 4..6)
    }

    @Test fun pipelineAnglesMatchTheSyntheticGeometry() {
        // Sanity check of the fixtures: the squat's bottom keyframe really is a deep squat in pixels.
        val bottom = archetypePoses("squat")[1]
        val f = SyntheticPose(GlyphView.SIDE).frame(0, bottom)
        val k = CoachJoints.angleAt(f, CoachJoints.Triple(app.klabs.kinetry.core.pose.PoseLandmark.LEFT_HIP, app.klabs.kinetry.core.pose.PoseLandmark.LEFT_KNEE, app.klabs.kinetry.core.pose.PoseLandmark.LEFT_ANKLE))!!
        assertTrue("knee $k", k in 70.0..100.0)
    }
}
