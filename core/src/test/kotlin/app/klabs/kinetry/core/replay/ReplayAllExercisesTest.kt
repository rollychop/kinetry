package app.klabs.kinetry.core.replay

import app.klabs.kinetry.core.coach.CoachState
import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.coach.HoldSide
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.glyph.Archetypes
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.FrameOps
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.TestContent
import app.klabs.kinetry.core.testing.run
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tester pass: every camera exercise recorded through its coach and re-run from the replay makes the same
 * decisions as live: reps, no-reps and reasons, reps per side, hold time, the top cue, and what the replay
 * itself says. Done for the person facing either way (mirrored), with tracking gaps, for the one-sided
 * holds on both sides with the side switch, and for each hold side.
 */
class ReplayAllExercisesTest {
    private val repo = TestContent.repo
    private val cameraExercises: List<Exercise> = repo.cameraExercises()

    /** Rep poses (top, bottom) for each built-in rep coach. */
    private fun repPoses(coachId: String): Pair<GlyphPose, GlyphPose> = when (coachId) {
        "squat" -> archetypePoses("squat").let { it[0] to it[1] }
        "lunge" -> archetypePoses("lunge").let { it[0] to it[1] }
        "glute_bridge" -> archetypePoses("bridge").let { it[0] to it[1] }
        "push_up" -> archetypePoses("push_up").let { it[0] to it[1] }
        "jumping_jack" -> archetypePoses("jump_jack").let { it[0] to it[1] }
        "single_leg_rdl" -> archetypePoses("hinge").let { it[0] to it[1] }
        "crunch", "reverse_crunch", "leg_raise", "v_up", "donkey_kick", "front_raise", "side_leg_raise" ->
            archetypePoses(coachId).let { it[0] to it[1] }
        "sumo_squat" -> archetypePoses("squat_sumo").let { it[0] to it[1] }
        "side_lunge" -> archetypePoses("lunge_lateral").let { it[0] to it[1] }
        else -> error("no rep poses for $coachId")
    }

    private fun gen(view: CameraView, seed: Int) =
        SyntheticPose(if (view == CameraView.FRONT) GlyphView.FRONT else GlyphView.SIDE, seed = seed, jitterPx = 1.5)

    /** [n] reps over [period] ms each, after 1 s standing, the later half on the other side when [sides]. */
    private fun repFrames(e: Exercise, n: Int = 6, period: Long = 1600, sides: Boolean = e.sides): List<PoseFrame> {
        val spec = e.camera!!
        val (a, b) = repPoses(spec.id)
        val g = gen(spec.view, e.id.hashCode())
        val total = 1000 + n * period + 1000
        return g.run(0, total, { t ->
            val l = t - 1000
            if (l < 0 || l >= n * period) a else {
                val rep = (l / period).toInt()
                val bottom = if (sides && rep >= n / 2) b.mirrored() else b
                val top = if (sides && rep >= n / 2) a.mirrored() else a
                GlyphPose.lerp(top, bottom, 0.95 * cycle(l, period))
            }
        })
    }

    private fun holdPose(e: Exercise): GlyphPose {
        val spec = e.camera!!
        if (spec.id == "plank") return GlyphPose.sym(torso = 77.0, shoulder = 77.0, elbow = 90.0)
        return Archetypes.forRef(e.glyph)!!.poses.last()
    }

    /** [seconds] of the hold, then (when [bothSides]) the same mirrored, with a short step-out between. */
    private fun holdFrames(e: Exercise, seconds: Long = 5, bothSides: Boolean = false): List<PoseFrame> {
        val spec = e.camera!!
        val p = holdPose(e)
        val g = gen(spec.view, e.id.hashCode())
        val level = if (spec.id == "plank") app.klabs.kinetry.core.glyph.GlyphPoint.L_ELBOW to app.klabs.kinetry.core.glyph.GlyphPoint.L_ANKLE else null
        val first = g.run(0, seconds * 1000, { p }, level)
        if (!bothSides) return first
        val out = seconds * 1000
        return first + g.run(out, 1000, { null }) + g.run(out + 1000, seconds * 1000, { p.mirrored() }, level)
    }

    /** Drops [gapMs] of frames (nobody seen) every [everyMs]: tracking comes and goes. */
    private fun withGaps(frames: List<PoseFrame>, everyMs: Long = 3000, gapMs: Long = 250): List<PoseFrame> =
        frames.map { f -> if (f.timestampMs % everyMs in (everyMs - gapMs) until everyMs) f.copy(landmarks = emptyList()) else f }

    private class Run(val bytes: ByteArray, val live: SessionSummary, val switchedAt: Long?)

    /** Records as the app does: coach, encoder, and the pipeline's side switch for one-sided holds. */
    private fun record(e: Exercise, frames: List<PoseFrame>, side: HoldSide = HoldSide.AUTO, oneSided: Boolean = false, target: Int = 3): Run {
        val spec = e.camera!!
        val header = ReplayKit.header(e.id, oneSided = oneSided, holdTargetSec = if (spec.kind == CameraKind.HOLD) target else 0).copy(holdSide = side.name)
        val session = Coaches.session(spec, side)
        val enc = ReplayEncoder(header)
        val codec = ChunkCodec()
        val out = ByteArrayOutputStream()
        out.write(enc.preamble())
        var switched: Long? = null
        for (f in frames) {
            val st: CoachState = session.update(f)
            enc.frame(f, st)
            if (oneSided && switched == null && st.holdSeconds >= target) {
                switched = f.timestampMs
                enc.switchSides(f.timestampMs)
            }
            while (true) out.write(codec.deflate(enc.takeChunk() ?: break))
        }
        enc.finish().forEach { out.write(codec.deflate(it)) }
        return Run(out.toByteArray(), session.summary(), switched)
    }

    private fun assertSame(what: String, live: SessionSummary, again: SessionSummary, replay: Replay, bySide: Boolean = true) {
        assertEquals(live.reps, again.reps, "$what reps")
        assertEquals(live.noReps, again.noReps, "$what no-reps")
        assertEquals(live.noRepsByReason, again.noRepsByReason, "$what reasons")
        assertEquals(live.repsBySide, again.repsBySide, "$what by side")
        assertEquals(live.traces.map { Triple(it.counted, it.reason, it.index) }, again.traces.map { Triple(it.counted, it.reason, it.index) }, "$what traces")
        assertEquals(live.holdSeconds, again.holdSeconds, 0.1, "$what hold")
        if (bySide) {
            assertEquals(live.holdSecondsBySide.keys, again.holdSecondsBySide.keys, "$what hold sides")
            for ((k, v) in live.holdSecondsBySide) assertEquals(v, again.holdSecondsBySide.getValue(k), 0.1, "$what hold $k")
        }
        assertEquals(live.totalSeconds, again.totalSeconds, 0.05, "$what active time")
        assertEquals(live.mostFrequentCue?.key, again.mostFrequentCue?.key, "$what top cue")
        assertEquals(live.reps, replay.reps.count { it.counted }, "$what replay's own count")
        assertEquals(live.noReps, replay.reps.count { !it.counted }, "$what replay's own no-reps")
        // The replay's REP side is the side whose count went up.
        val bySide = replay.reps.filter { it.counted && it.side != null }.groupingBy { it.side!! }.eachCount()
        if (live.repsBySide.isNotEmpty()) assertEquals(live.repsBySide.filterValues { it > 0 }, bySide, "$what replay's reps by side")
    }

    private fun check(what: String, e: Exercise, run: Run): SessionSummary {
        val replay = ReplayKit.read(run.bytes)
        assertTrue(replay.complete, "$what complete")
        assertEquals(0, replay.badChunks, what)
        val again = ReplayKit.rerun(replay)
        // Symmetric holds (mountain, goddess…) have no working side: see aSymmetricHoldPicksTheSameSideOnReRun.
        assertSame(what, run.live, again, replay, bySide = e.sides)
        // The timeline agrees: all counted reps are counted at the end, none before the first.
        val tl = ReplayTimeline(replay)
        assertEquals(run.live.reps, tl.repCountAt(tl.durationMs), "$what count at the end")
        assertEquals(0, tl.repCountAt(-1), "$what count before the start")
        if (run.switchedAt != null) {
            val sw = replay.events.filterIsInstance<ReplayEvent.SwitchSides>()
            assertEquals(listOf(run.switchedAt), sw.map { it.t }, "$what switch sides")
            assertEquals(1, tl.markers().count { it is ReplayTimeline.Marker.SwitchSides }, "$what switch marker")
        }
        // Tuning CSV: one row per frame.
        val lines = TuningExport.csv(replay).trimEnd('\n').split('\n').filterNot { it.startsWith("#") }
        assertEquals(replay.frameCount + 1, lines.size, "$what csv rows")
        return again
    }

    @Test fun thereAreThirtySevenCameraExercisesAndEveryCoachIsBuiltFromItsHeader() {
        assertEquals(37, cameraExercises.size, cameraExercises.map { it.id }.toString())
        for (e in cameraExercises) {
            val h = ReplayKit.header(e.id)
            val back = ReplayFormat.json.decodeFromString(RecordingHeader.serializer(), ReplayFormat.json.encodeToString(RecordingHeader.serializer(), h))
            assertEquals(h, back, e.id)
            val rebuilt = ReplayKit.sessionFor(back).coach
            val made = Coaches.create(e.camera!!)
            assertEquals(made.kind, rebuilt.kind, e.id)
            assertEquals(made.view, rebuilt.view, e.id)
            assertEquals(made.keyLabel, rebuilt.keyLabel, e.id)
            assertEquals(made::class, rebuilt::class, e.id)
        }
    }

    @Test fun everyRepExerciseReRunsTheSameFacingEitherWayAndWithGaps() {
        var counted = 0
        for (e in cameraExercises.filter { it.camera!!.kind == CameraKind.REPS }) {
            val frames = repFrames(e)
            for ((label, fs) in listOf("plain" to frames, "turned round" to frames.map(FrameOps::turnAround), "with gaps" to withGaps(frames))) {
                val s = check("${e.id} $label", e, record(e, fs))
                if (label == "plain") counted += if (s.reps > 0) 1 else 0
            }
        }
        // The synthetic poses are real reps for most of them (variants such as knee push-ups may not count).
        assertTrue(counted >= 9, "$counted rep exercises counted reps")
    }

    @Test fun everyHoldReRunsTheSameFacingEitherWayAndWithGaps() {
        var held = 0
        for (e in cameraExercises.filter { it.camera!!.kind == CameraKind.HOLD }) {
            val frames = holdFrames(e)
            for ((label, fs) in listOf("plain" to frames, "turned round" to frames.map(FrameOps::turnAround), "with gaps" to withGaps(frames))) {
                val s = check("${e.id} $label", e, record(e, fs))
                if (label == "plain" && s.holdSeconds > 2.0) held++
            }
        }
        assertTrue(held >= 6, "$held holds were held")
    }

    @Test fun oneSidedHoldsReRunTheSameOnBothSidesWithTheSwitch() {
        val oneSided = cameraExercises.filter { it.sides && it.camera!!.kind == CameraKind.HOLD && it.camera!!.view == CameraView.FRONT }
        assertEquals(setOf("tree_pose", "warrior_2", "triangle_pose"), oneSided.map { it.id }.toSet())
        for (e in oneSided) {
            for (side in HoldSide.entries) {
                val run = record(e, holdFrames(e, seconds = 5, bothSides = true), side = side, oneSided = true)
                check("${e.id} $side", e, run)
                val replay = ReplayKit.read(run.bytes)
                assertEquals(side.name, replay.header.holdSide)
                assertTrue(replay.header.oneSided && replay.header.holdTargetSec == 3)
                if (side == HoldSide.AUTO) {
                    assertTrue(run.switchedAt != null, "${e.id}: the first side reached its target")
                    // Both sides were held (AUTO follows the user to the other side).
                    assertTrue(run.live.holdSeconds > 6.0, "${e.id} held ${run.live.holdSeconds}")
                    // Hold time and phase are on every frame and the replay's last frame has the coach's total.
                    val last = (0 until replay.frameCount).last { replay.holdSeconds(it) != null }
                    assertEquals(run.live.holdSeconds, replay.holdSeconds(last)!!, 0.11)
                }
            }
        }
    }

    @Test fun twoSidedRepExercisesKeepTheirSidesThroughTheReplay() {
        for (e in cameraExercises.filter { it.sides && it.camera!!.kind == CameraKind.REPS }) {
            val run = record(e, repFrames(e, n = 8, sides = true))
            check("${e.id} both legs", e, run)
            if (run.live.repsBySide.values.sum() > 0) {
                val r = ReplayKit.read(run.bytes)
                assertTrue(r.reps.filter { it.counted }.all { it.side != null }, "${e.id}: every counted rep names its side")
            }
        }
    }

    /**
     * A front-view hold in AUTO picks its working side on the first judged frame by the smaller of two
     * float error sums. For a symmetric pose the two are equal but for noise, so the replay's 1e-4
     * rounding can tip the choice: the re-run then books the same seconds to the other side
     * (holdSecondsBySide), though the total is the same.
     */
    @Test fun aSymmetricHoldPicksTheSameSideOnReRun() {
        val diverged = mutableListOf<String>()
        for (e in cameraExercises.filter { it.camera!!.kind == CameraKind.HOLD && it.camera!!.view == CameraView.FRONT }) {
            val run = record(e, holdFrames(e))
            val again = ReplayKit.rerun(ReplayKit.read(run.bytes))
            if (run.live.holdSecondsBySide.keys != again.holdSecondsBySide.keys) diverged += "${e.id} ${run.live.holdSecondsBySide} vs ${again.holdSecondsBySide}"
        }
        assertTrue(diverged.isEmpty(), diverged.joinToString("; "))
    }

    @Test fun aCameraFlipMidSetIsKeptAndDoesNotChangeTheCoaching() {
        val e = repo.exercise("squat")!!
        val frames = repFrames(e)
        val session = Coaches.session(e.camera!!)
        val enc = ReplayEncoder(ReplayKit.header("squat"))
        val codec = ChunkCodec()
        val out = ByteArrayOutputStream().apply { write(enc.preamble()) }
        for ((i, f) in frames.withIndex()) {
            if (i == frames.size / 2) enc.front = false
            enc.frame(f, session.update(f))
            while (true) out.write(codec.deflate(enc.takeChunk() ?: break))
        }
        enc.finish().forEach { out.write(codec.deflate(it)) }
        val replay = ReplayKit.read(out.toByteArray())
        assertEquals(listOf(true, false), replay.cameras.map { it.front })
        assertEquals(frames.size / 2, replay.cameras[1].frameIndex)
        assertEquals(true, replay.cameraAt(frames.size / 2 - 1).front)
        assertEquals(false, replay.cameraAt(frames.size - 1).front)
        assertSame("flip", session.summary(), ReplayKit.rerun(replay), replay)
    }
}
