package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.run
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Rep counters on synthetic 33-landmark frames built from glyph keyframes (30 fps, Gaussian jitter,
 * occasional low-visibility frames).
 */
class RepCoachSyntheticTest {
    private val period = 1500L

    private fun lerp(a: GlyphPose, b: GlyphPose) = { t: Double -> GlyphPose.lerp(a, b, t) }

    /**
     * Frames: [restMs] at the start pose, [reps] cosine reps reaching [depth] (0..1 of the way to
     * the bottom keyframe), then [restMs] again.
     */
    private fun reps(gen: SyntheticPose, at: (Double) -> GlyphPose, reps: Int, depth: Double, restMs: Long = 1000, start: Long = 0): List<PoseFrame> {
        val total = restMs * 2 + reps * period
        return gen.run(start, total, { t ->
            val local = t - start
            val inReps = local - restMs
            if (inReps < 0 || inReps >= reps * period) at(0.0) else at(depth * cycle(inReps, period))
        })
    }

    private fun session(coach: ExerciseCoach, frames: List<PoseFrame>): Pair<CoachSession, List<CoachState>> {
        val s = CoachSession(coach)
        return s to frames.map(s::update)
    }

    // --- Squat ---------------------------------------------------------------------------------

    private val squat = archetypePoses("squat").let { lerp(it[0], it[1]) }

    @Test
    fun squatCountsCleanReps() {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.5)
        // Knee 180° → 85° → 180°.
        val (s, states) = session(SquatCoach(), reps(gen, squat, 5, 0.95))
        val sum = s.summary()
        assertEquals(5, sum.reps)
        assertEquals(0, sum.noReps)
        assertEquals(5, sum.traces.size)
        sum.traces.forEach { assertTrue(it.minAngle in 75.0..95.0 && it.maxAngle > 160.0, "trace $it") }
        assertEquals(FramingStatus.OK, states.last().framing)
        assertEquals("KNEE", states.last().keyLabel)
    }

    @Test
    fun squatShallowRepsAreNoRepsWithDepthCue() {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.5)
        // Knee only reaches 120°.
        val (s, states) = session(SquatCoach(), reps(gen, squat, 3, 0.6))
        val sum = s.summary()
        assertEquals(0, sum.reps)
        assertEquals(3, sum.noReps)
        assertEquals(mapOf(NoRepReason.DEPTH to 3), sum.noRepsByReason)
        assertTrue(states.any { it.cue?.key == CueKey.GO_LOWER.key })
        assertEquals(CueKey.GO_LOWER.key, sum.mostFrequentCue?.key)
    }

    @Test
    fun squatJitterAtDepthThresholdDoesNotDoubleCount() {
        // Bottom of each rep sits right at the 100° depth threshold, with heavy jitter and a long pause.
        val gen = SyntheticPose(GlyphView.SIDE, seed = 11, jitterPx = 4.0)
        val bottom = 0.81 // knee ≈ 99°
        val frames = gen.run(0, 1000 + 4 * 3000 + 1000, { t ->
            val local = t - 1000
            if (local < 0 || local >= 4 * 3000) squat(0.0) else {
                val p = local % 3000
                when {
                    p < 700 -> squat(bottom * p / 700.0)
                    p < 2000 -> squat(bottom) // dwell at the threshold
                    p < 2700 -> squat(bottom * (2700 - p) / 700.0)
                    else -> squat(0.0)
                }
            }
        })
        val (s, _) = session(SquatCoach(), frames)
        assertEquals(4, s.summary().reps + s.summary().noReps, "each dwell is one attempt")
        assertTrue(s.summary().reps >= 3)
    }

    @Test
    fun squatShortVisibilityGapPausesWithoutCounting() {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0)
        // Every rep has 250 ms of low-visibility frames near the bottom.
        val frames = gen.run(0, 1000 + 4 * period + 1000, { t ->
            val local = t - 1000
            if (local < 0 || local >= 4 * period) squat(0.0) else squat(0.95 * cycle(local, period))
        }, visibility = { t ->
            val local = t - 1000
            if (local >= 0 && local < 4 * period && (local % period) in 600L..850L) 0.1f else 0.95f
        })
        val (s, states) = session(SquatCoach(), frames)
        assertEquals(4, s.summary().reps)
        assertEquals(0, s.summary().noReps)
        // Reps never advance during the gap frames.
        var prev = 0
        frames.zip(states).forEach { (f, st) ->
            if (f.landmarks[25].visibility < 0.5f) assertEquals(prev, st.reps)
            prev = st.reps
        }
    }

    @Test
    fun squatLongGapAbandonsRepInProgress() {
        val gen = SyntheticPose(GlyphView.SIDE)
        val frames = gen.run(0, 1000 + 2 * period + 1500 + 1000, { t ->
            val local = t - 1000
            when {
                local < 0 -> squat(0.0)
                local < period -> squat(0.95 * cycle(local, period))       // rep 1
                local < period + 600 -> squat(0.95 * cycle(local - period, period))
                local < period + 1800 -> null                              // person lost for 1.2 s mid-rep
                local < period + 2400 -> squat(0.0)
                local < 2 * period + 2400 -> squat(0.95 * cycle(local - period - 2400, period))
                else -> squat(0.0)
            }
        })
        val (s, states) = session(SquatCoach(), frames)
        assertEquals(2, s.summary().reps, "the interrupted rep must not count")
        assertTrue(states.any { it.framing == FramingStatus.NO_PERSON })
    }

    @Test
    fun squatChestUpCueWhenLeaningTooFar() {
        val gen = SyntheticPose(GlyphView.SIDE)
        val lean = archetypePoses("squat").let { lerp(it[0], it[1].copy(torso = 60.0, lShoulder = 150.0, rShoulder = 150.0)) }
        val (_, states) = session(SquatCoach(), reps(gen, lean, 3, 0.95))
        assertTrue(states.any { it.cue?.key == CueKey.CHEST_UP.key })
    }

    // --- Push-up -------------------------------------------------------------------------------

    private val push = archetypePoses("push_up").let { lerp(it[0], it[1]) }

    @Test
    fun pushUpCountsCleanReps() {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.5)
        val (s, _) = session(PushUpCoach(), reps(gen, push, 4, 0.95))
        assertEquals(4, s.summary().reps)
        assertEquals(0, s.summary().noReps)
    }

    @Test
    fun pushUpLockoutStaysAt155() {
        // research-pose.md and PushUpCoach: a rep ends once the elbow is back to 155° (soft elbows still count).
        assertEquals(155.0, CoachThresholds().pushUp.rest)
    }

    @Test
    fun pushUpShallowRepsCueChestLower() {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0)
        val (s, states) = session(PushUpCoach(), reps(gen, push, 3, 0.5))
        assertEquals(0, s.summary().reps)
        assertEquals(3, s.summary().noRepsByReason[NoRepReason.DEPTH])
        assertTrue(states.any { it.cue?.key == CueKey.CHEST_LOWER.key })
    }

    @Test
    fun pushUpSaggingHipsRaiseSafetyCue() {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0)
        val top = archetypePoses("push_up")[0]
        val sag = top.copy(lHip = -25.0, rHip = -25.0)
        val frames = gen.run(0, 1000, { top }) + gen.run(1000, 2000, { sag })
        val (_, states) = session(PushUpCoach(), frames)
        val first = states.first { it.cue?.key == CueKey.HIPS_SAG.key }
        assertTrue(first.timestampMs >= 1400, "cue at ${first.timestampMs}")
        assertEquals(CueKey.HIPS_SAG.key, first.spoken?.key)
        assertTrue(states.filter { it.timestampMs < 1400 }.none { it.cue?.key == CueKey.HIPS_SAG.key })
    }

    // --- Lunge ---------------------------------------------------------------------------------

    @Test
    fun lungeCountsEachFrontLegSeparately() {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0, farVisibility = 0.9f)
        val (stand, bottomL) = archetypePoses("lunge")
        val bottomR = bottomL.copy(lHip = bottomL.rHip, lKnee = bottomL.rKnee, rHip = bottomL.lHip, rKnee = bottomL.lKnee)
        val frames = gen.run(0, 1000 + 6 * period + 1000, { t ->
            val local = t - 1000
            if (local < 0 || local >= 6 * period) stand else {
                val bottom = if ((local / period) % 2 == 0L) bottomL else bottomR
                GlyphPose.lerp(stand, bottom, 0.95 * cycle(local, period))
            }
        })
        val (s, _) = session(LungeCoach(), frames)
        val sum = s.summary()
        assertEquals(6, sum.reps)
        assertEquals(mapOf(Side.LEFT to 3, Side.RIGHT to 3), sum.repsBySide)
        assertEquals(listOf(Side.LEFT, Side.RIGHT, Side.LEFT, Side.RIGHT, Side.LEFT, Side.RIGHT), sum.traces.map { it.side })
    }

    @Test
    fun lungeBackKneeTooStraightIsCued() {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0, farVisibility = 0.9f)
        val (stand, bottom) = archetypePoses("lunge")
        val straightBack = bottom.copy(rKnee = 20.0)
        val (s, states) = session(LungeCoach(), reps(gen, lerp(stand, straightBack), 2, 0.95))
        assertEquals(2, s.summary().reps)
        assertTrue(states.any { it.cue?.key == CueKey.BACK_KNEE_LOWER.key })
    }

    // --- Glute bridge --------------------------------------------------------------------------

    private val bridge = archetypePoses("bridge").let { lerp(it[0], it[1]) }

    @Test
    fun bridgeCountsCleanReps() {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0)
        val (s, states) = session(GluteBridgeCoach(), reps(gen, bridge, 4, 1.0))
        assertEquals(4, s.summary().reps)
        assertEquals(0, s.summary().noReps)
        assertTrue(states.none { it.cue?.key == CueKey.DONT_ARCH.key })
    }

    @Test
    fun bridgeLowRepsAndArchingAreCued() {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0)
        val (low, lowStates) = session(GluteBridgeCoach(), reps(gen, bridge, 3, 0.7))
        assertEquals(0, low.summary().reps)
        assertEquals(3, low.summary().noRepsByReason[NoRepReason.DEPTH])
        assertTrue(lowStates.any { it.cue?.key == CueKey.HIPS_HIGHER.key })

        val (down, up) = archetypePoses("bridge")
        val arch = up.copy(lHip = -15.0, rHip = -15.0)
        val frames = gen.run(0, 1000, { down }) + gen.run(1000, 1400, { GlyphPose.lerp(down, arch, (it - 1000) / 400.0) }) +
            gen.run(1400, 3000, { arch })
        val (_, states) = session(GluteBridgeCoach(), frames)
        assertTrue(states.any { it.cue?.key == CueKey.DONT_ARCH.key })
    }

    // --- Jumping jack --------------------------------------------------------------------------

    private val jack = archetypePoses("jump_jack").let { lerp(it[0], it[1]) }

    @Test
    fun jumpingJackCountsCleanReps() {
        val gen = SyntheticPose(GlyphView.FRONT, jitterPx = 1.5)
        val frames = gen.run(0, 1000 + 8 * 900L + 1000, { t ->
            val local = t - 1000
            if (local < 0 || local >= 8 * 900) jack(0.0) else jack(cycle(local, 900))
        })
        val (s, _) = session(JumpingJackCoach(), frames)
        assertEquals(8, s.summary().reps)
        assertEquals(0, s.summary().noReps)
    }

    @Test
    fun jumpingJackArmsNotOverheadIsNoRep() {
        val gen = SyntheticPose(GlyphView.FRONT, jitterPx = 1.0)
        val (closed, open) = archetypePoses("jump_jack")
        val lowArms = open.copy(lShoulder = 95.0, rShoulder = 95.0)
        val (s, states) = session(JumpingJackCoach(), reps(gen, lerp(closed, lowArms), 3, 1.0))
        assertEquals(0, s.summary().reps)
        assertEquals(3, s.summary().noReps)
        assertTrue(states.any { it.cue?.key == CueKey.HANDS_OVERHEAD.key })
        assertTrue(states.none { it.cue?.key == CueKey.FEET_WIDER.key })
    }

    @Test
    fun stepJackCountsOnArmsAlone() {
        val gen = SyntheticPose(GlyphView.FRONT, jitterPx = 1.0)
        val (closed, open) = archetypePoses("jump_jack")
        val armsOnly = open.copy(lHip = 4.0, rHip = 4.0, lift = 0.0)
        val (s, _) = session(JumpingJackCoach(armsOnly = true), reps(gen, lerp(closed, armsOnly), 4, 1.0))
        assertEquals(4, s.summary().reps)
        val (full, _) = session(JumpingJackCoach(), reps(SyntheticPose(GlyphView.FRONT), lerp(closed, armsOnly), 2, 1.0))
        assertEquals(0, full.summary().reps, "feet together is not a full jumping jack")
    }

    @Test
    fun coachResetStartsOver() {
        val gen = SyntheticPose(GlyphView.SIDE)
        val coach = SquatCoach()
        val s = CoachSession(coach)
        reps(gen, squat, 2, 0.95).forEach(s::update)
        assertEquals(2, s.summary().reps)
        s.reset()
        assertEquals(0, s.summary().reps)
        assertTrue(coach.traces().isEmpty())
        reps(gen, squat, 1, 0.95, start = 20_000).forEach(s::update)
        assertEquals(1, s.summary().reps)
    }
}
