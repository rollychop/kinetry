package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.glyph.Archetypes
import app.klabs.kinetry.core.glyph.GlyphKinematics
import app.klabs.kinetry.core.glyph.GlyphPoint
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.FrameOps
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.TestContent
import app.klabs.kinetry.core.testing.at
import kotlin.math.sin
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Plank and yoga holds under noise, frame rates, mirroring, grace periods, drift and cue timing. */
class HoldStressTest {
    private val plank = GlyphPose.sym(torso = 77.0, shoulder = 77.0, elbow = 90.0)
    private val plankLevel = GlyphPoint.L_ELBOW to GlyphPoint.L_ANKLE

    /** Plank with the hips bent by [hip] (− = sag) and the upper arms kept vertical. */
    private fun plankWithHips(hip: Double): GlyphPose {
        var p = plank.copy(lHip = hip, rHip = hip)
        repeat(4) {
            p = GlyphKinematics.level(p, GlyphView.SIDE, GlyphPoint.L_ELBOW, GlyphPoint.L_ANKLE)
            p = p.copy(lShoulder = p.torso, rShoulder = p.torso)
        }
        return p
    }

    private fun run(coach: ExerciseCoach, frames: List<PoseFrame>): Pair<SessionSummary, List<CoachState>> {
        val s = CoachSession(coach)
        val states = frames.map(s::update)
        return s.summary() to states
    }

    private val yogaIds = listOf("mountain_pose", "tree_pose", "warrior_2", "chair_pose", "downward_dog", "triangle_pose", "goddess_pose")

    private fun spec(id: String) = TestContent.repo.exercise(id)!!.camera!!
    private fun yogaPose(id: String) = Archetypes.forRef(TestContent.repo.exercise(id)!!.glyph)!!.poses.last()
    private fun yogaView(id: String) = if (spec(id).view == CameraView.FRONT) GlyphView.FRONT else GlyphView.SIDE

    // --- Plank -----------------------------------------------------------------------------------

    @Test
    fun plankAccruesAtEveryFrameRateWithRealisticNoise() {
        for (fps in listOf(15, 30, 60)) for (j in listOf(0.0, 0.005, 0.01)) {
            val frames = SyntheticPose(GlyphView.SIDE, seed = 3).at(fps, 0, 10_000, j, plankLevel) { plank }
            val held = run(PlankCoach(), frames).first.holdSeconds
            assertTrue(held >= 9.4, "fps $fps noise $j held $held of 10 s")
            assertEquals(held, run(PlankCoach(), frames.map(FrameOps::turnAround)).first.holdSeconds, 1e-9, "facing the other way")
        }
    }

    @Ignore("BUG: PlankCoach gates in-pose on the raw, unsmoothed elbow angle; at 2% landmark noise a perfect forearm plank accrues 0 s of 10 s at 30 and 60 fps (8.5 s at 15 fps)")
    @Test
    fun plankAccruesWithHeavyNoise() {
        for (fps in listOf(15, 30, 60)) {
            val frames = SyntheticPose(GlyphView.SIDE, seed = 3).at(fps, 0, 10_000, 0.02, plankLevel) { plank }
            val held = run(PlankCoach(), frames).first.holdSeconds
            assertTrue(held >= 8.0, "fps $fps held $held of 10 s")
        }
    }

    @Test
    fun smallHipWobbleInsideTheBandKeepsCounting() {
        // Hips wobble ±8° around straight at 0.5 Hz: inside the 165–195° band all the time.
        val frames = SyntheticPose(GlyphView.SIDE, seed = 3).at(30, 0, 10_000, 0.005) { t -> plankWithHips(8.0 * sin(2 * Math.PI * t / 2000.0)) }
        val (sum, states) = run(PlankCoach(), frames)
        assertTrue(sum.holdSeconds >= 9.4, "held ${sum.holdSeconds}")
        assertTrue(states.none { it.cue?.key == CueKey.HIPS_SAG.key || it.cue?.key == CueKey.HIPS_HIGH.key })
    }

    @Test
    fun graceKeepsAShortSagAndDropsALongOne() {
        fun withSag(fromMs: Long, ms: Long) = SyntheticPose(GlyphView.SIDE, seed = 3).at(30, 0, 8000, 0.0) { t ->
            if (t in fromMs until fromMs + ms) plankWithHips(-30.0) else plankWithHips(0.0)
        }
        val short = run(PlankCoach(), withSag(4000, 300)).first.holdSeconds
        assertTrue(short >= 7.4, "300 ms wobble: held $short of 8 s")
        val long = run(PlankCoach(), withSag(4000, 2000)).first.holdSeconds
        // 2 s sag: the sag, plus the 0.5 s start delay after it, minus filter lag, is not counted.
        assertTrue(long in 5.0..6.3, "2 s sag: held $long of 8 s")
        assertTrue(long < short - 1.5)
    }

    @Test
    fun turningRoundMidPlankKeepsTheTime() {
        for (fps in listOf(15, 30, 60)) {
            val frames = SyntheticPose(GlyphView.SIDE, seed = 3).at(fps, 0, 10_000, 0.005, plankLevel) { plank }
                .map { if (it.timestampMs >= 5000) FrameOps.turnAround(it) else it }
            val held = run(PlankCoach(), frames).first.holdSeconds
            assertTrue(held >= 9.4, "fps $fps held $held of 10 s")
        }
    }

    @Test
    fun slowSagStopsTheTimerAndCuesAfterPersistence() {
        // Hips sag linearly from 0° to −30° between t = 2 s and t = 12 s.
        val frames = SyntheticPose(GlyphView.SIDE, seed = 3).at(30, 0, 14_000, 0.0) { t ->
            plankWithHips(-30.0 * ((t - 2000).coerceIn(0, 10_000) / 10_000.0))
        }
        val coach = PlankCoach()
        val faults = frames.map { coach.update(it) }
        val firstFault = faults.first { f -> f.faults.any { it.key == CueKey.HIPS_SAG.key } }.timestampMs
        val (sum, states) = run(PlankCoach(), frames)
        val shown = states.first { it.cue?.key == CueKey.HIPS_SAG.key }
        assertTrue(shown.timestampMs - firstFault in 400..450, "fault from $firstFault, shown at ${shown.timestampMs}")
        assertEquals(CueKey.HIPS_SAG.key, shown.spoken?.key)
        assertEquals(1, states.count { it.spoken?.key == CueKey.HIPS_SAG.key }, "spoken once")
        // No time accrues after the fault started (beyond the grace period, which is dropped).
        val heldAtFault = states.last { it.timestampMs < firstFault }.holdSeconds
        assertEquals(heldAtFault, sum.holdSeconds, 0.001)
    }

    // --- Yoga ------------------------------------------------------------------------------------

    @Test
    fun everyYogaHoldAccruesWithNoiseOnBothSidesAndFrameRates() {
        for (id in yogaIds) for (fps in listOf(15, 30, 60)) for (j in listOf(0.005, 0.01)) {
            val frames = SyntheticPose(yogaView(id), seed = 4).at(fps, 0, 10_000, j) { yogaPose(id) }
            val held = run(Coaches.create(spec(id)), frames).first.holdSeconds
            assertTrue(held >= 9.0, "$id fps $fps noise $j held $held")
            val mirrored = run(Coaches.create(spec(id)), frames.map(FrameOps::turnAround)).first.holdSeconds
            assertTrue(mirrored >= 9.0, "$id mirrored fps $fps noise $j held $mirrored")
        }
    }

    @Test
    fun oneSidedFrontPosesFollowTheWorkingLeg() {
        for (id in listOf("tree_pose", "warrior_2")) {
            val pose = yogaPose(id)
            val auto = Coaches.create(spec(id)) as PoseHoldCoach
            val (r, _) = run(auto, SyntheticPose(GlyphView.FRONT, seed = 2).at(30, 0, 5000, 0.005) { pose })
            assertTrue(r.holdSeconds > 4.4, "$id right ${r.holdSeconds}")
            // Switching legs mid-hold: AUTO follows after a short pause.
            val switching = SyntheticPose(GlyphView.FRONT, seed = 2).at(30, 0, 10_000, 0.005) { t -> if (t < 5000) pose else pose.mirrored() }
            val coach = Coaches.create(spec(id)) as PoseHoldCoach
            val (s, _) = run(coach, switching)
            assertEquals(app.klabs.kinetry.core.geom.Side.LEFT, coach.workingSide, id)
            assertTrue(s.holdSeconds > 8.5, "$id switched legs held ${s.holdSeconds}")
        }
    }

    @Test
    fun driftingOutOfEachYogaPoseStopsTheTimerAndCuesAfterPersistence() {
        val stand = archetypePoses("stand")[0]
        for (id in yogaIds) for (mirror in listOf(false, true)) {
            val pose = yogaPose(id)
            val away = if (id == "mountain_pose") stand.copy(lHip = 40.0, lKnee = 60.0, rHip = 40.0, rKnee = 60.0) else stand
            // 2 s in pose, then 8 s drifting linearly to standing, then 2 s standing.
            val raw = SyntheticPose(yogaView(id), seed = 1).at(30, 0, 12_000, 0.0) { t ->
                GlyphPose.lerp(pose, away, ((t - 2000).coerceIn(0, 8000)) / 8000.0)
            }
            val frames = if (mirror) raw.map(FrameOps::turnAround) else raw
            val probe = Coaches.create(spec(id))
            val coachFrames = frames.map { probe.update(it) }
            // Earliest frame at which some fault key has been present continuously for 400 ms.
            val since = HashMap<String, Long>()
            var expected: Long? = null
            for (f in coachFrames) {
                val keys = f.faults.map { it.key }.toSet()
                since.keys.retainAll(keys)
                keys.forEach { since.getOrPut(it) { f.timestampMs } }
                if (expected == null && since.values.any { f.timestampMs - it >= 400 }) expected = f.timestampMs
            }
            val label = "$id${if (mirror) " mirrored" else ""}"
            requireNotNull(expected) { "$label never left its tolerance" }
            val (sum, states) = run(Coaches.create(spec(id)), frames)
            val firstCue = states.first { it.cue != null && it.cue!!.key.startsWith("pose.$id.") }
            assertEquals(expected, firstCue.timestampMs, "$label first pose cue")
            assertEquals(firstCue.cue, firstCue.spoken, "$label cue spoken when it first shows")
            val firstFault = coachFrames.first { it.faults.isNotEmpty() }.timestampMs
            assertTrue(firstCue.timestampMs - firstFault >= 400, "$label cue before 400 ms persistence")
            // The timer stops at the first fault frame (grace time is dropped once the user stays out).
            val heldBefore = states.last { it.timestampMs < firstFault }.holdSeconds
            assertTrue(sum.holdSeconds <= heldBefore + 0.001, "$label held ${sum.holdSeconds} > $heldBefore")
            assertTrue(sum.holdSeconds >= 1.9, "$label held ${sum.holdSeconds} before drifting")
        }
    }

    @Test
    fun suddenlyLeavingAPoseCuesWithinAboutHalfASecondAndSpeaksOnce() {
        val stand = archetypePoses("stand")[0]
        for (id in listOf("tree_pose", "warrior_2", "goddess_pose", "triangle_pose", "mountain_pose")) {
            val bad = if (id == "mountain_pose") stand.copy(lHip = 40.0, lKnee = 60.0) else stand
            val frames = SyntheticPose(GlyphView.FRONT, seed = 1).at(30, 0, 7000, 0.005) { t -> if (t < 3000) yogaPose(id) else bad }
            val (_, states) = run(Coaches.create(spec(id)), frames)
            val first = states.first { it.cue?.key?.startsWith("pose.$id.") == true }
            assertTrue(first.timestampMs in 3400..3900, "$id first cue at ${first.timestampMs}")
            val spokenKeys = states.mapNotNull { it.spoken?.key }.filter { it.startsWith("pose.") }
            assertEquals(spokenKeys.distinct(), spokenKeys, "$id: a pose cue was spoken twice within 4 s: $spokenKeys")
            // Before leaving the pose only "Looks good" shows.
            assertTrue(states.filter { it.timestampMs in 600 until 3000 }.all { it.cue?.key == CueKey.LOOKS_GOOD.key }, id)
        }
    }

    @Test
    fun yogaHoldPausesWhileThePersonIsGone() {
        val id = "warrior_2"
        val frames = SyntheticPose(GlyphView.FRONT, seed = 1).at(30, 0, 9000, 0.005) { t -> if (t in 3000 until 6000) null else yogaPose(id) }
        val (sum, states) = run(Coaches.create(spec(id)), frames)
        assertTrue(sum.holdSeconds in 5.0..6.0, "held ${sum.holdSeconds}")
        assertTrue(states.any { it.framing == FramingStatus.NO_PERSON })
        assertEquals(9.0, sum.totalSeconds, 0.05)
    }

    // --- HoldTimer timestamps ----------------------------------------------------------------------

    @Test
    fun holdTimerAtDifferentFrameRatesCountsTheSame() {
        for (dt in listOf(16L, 33L, 66L, 100L)) {
            val t = HoldTimer()
            var ts = 0L
            while (ts <= 10_000) { t.update(ts, true); ts += dt }
            assertTrue(t.heldMs in (10_000 - dt)..10_000, "dt $dt held ${t.heldMs}")
        }
    }

    @Test
    fun holdTimerIgnoresDuplicateTimestamps() {
        val t = HoldTimer()
        for (i in 0..100) { t.update(i * 50L, true); t.update(i * 50L, true) }
        assertEquals(5000, t.heldMs)
    }

    @Ignore("BUG: HoldTimer trusts timestamps; one backwards timestamp makes the next frame's dt span the jump, so a 4 s plank counts 5.9 s (held can exceed wall time)")
    @Test
    fun holdTimerNeverCountsMoreThanWallTime() {
        val t = HoldTimer()
        (0..10).forEach { t.update(it * 100L, true) }
        t.update(0, true) // one stale timestamp
        (11..12).forEach { t.update(it * 100L, true) }
        assertTrue(t.heldMs <= 1200, "held ${t.heldMs} ms in 1200 ms")
        // Same through the plank coach.
        val g = SyntheticPose(GlyphView.SIDE, seed = 3).at(30, 0, 4000, 0.0, plankLevel) { plank }
        val glitched = g.take(60) + FrameOps.at(g[60], 0) + g.drop(60)
        val held = run(PlankCoach(), glitched).first.holdSeconds
        assertTrue(held <= 4.0, "plank held $held s in a 4 s clip")
    }
}
