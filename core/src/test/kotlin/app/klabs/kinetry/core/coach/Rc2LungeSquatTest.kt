package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import app.klabs.kinetry.core.testing.FrameOps
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.at
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * rc2 tester: lunge / split squat per-leg counting beyond the implementer's own tests (alternating
 * legs, the far leg as the front leg while hidden, 1% landmark noise, walking and high knees), and
 * the squat box step-down / both-knees debounce edges.
 */
class Rc2LungeSquatTest {
    private fun run(coach: ExerciseCoach, frames: List<PoseFrame>): Pair<SessionSummary, List<CoachState>> {
        val s = CoachSession(coach)
        val states = frames.map(s::update)
        return s.summary() to states
    }

    private val stand = archetypePoses("lunge")[0]

    /** Lunge bottom with [front] forward: front knee ~[frontKnee]° interior, back knee a bit straighter. */
    private fun bottom(front: Side, frontKnee: Double = 85.0): GlyphPose {
        val p = GlyphPose(torso = 5.0, lShoulder = 10.0, lHip = 90.0, lKnee = 180 - frontKnee, rHip = -10.0, rKnee = 180 - (frontKnee + 15))
        return if (front == Side.LEFT) p else p.copy(lHip = p.rHip, lKnee = p.rKnee, rHip = p.lHip, rKnee = p.lKnee)
    }

    private fun dimFar(frames: List<PoseFrame>, lo: Float, hi: Float, seed: Int = 4): List<PoseFrame> {
        val rng = Random(seed)
        return frames.map { FrameOps.visibility(it, FrameOps.RIGHT_BODY, lo + (hi - lo) * rng.nextFloat()) }
    }

    private val period = 2400L

    /** 1.5 s standing, then one lunge per entry of [fronts] (from standing, back to standing), 1.5 s standing. */
    private fun lunges(fronts: List<Side>, fps: Int, noise: Double = 0.004, seed: Int = 11): List<PoseFrame> {
        val n = fronts.size
        return SyntheticPose(GlyphView.SIDE, seed = seed, farVisibility = 0.3f).at(fps, 0, 1500L + n * period + 1500, noise) { t ->
            val l = t - 1500
            if (l < 0 || l >= n * period) stand else GlyphPose.lerp(stand, bottom(fronts[(l / period).toInt()]), cycle(l, period))
        }
    }

    // --- Lunge / split squat ----------------------------------------------------------------------

    @Test
    fun alternatingLungesTallyEachLeg() {
        val fronts = List(6) { if (it % 2 == 0) Side.LEFT else Side.RIGHT }
        for (fps in listOf(15, 30)) for ((lo, hi) in listOf(0.9f to 0.9f, 0.3f to 0.3f, 0.2f to 0.5f)) {
            val (sum, _) = run(LungeCoach(), dimFar(lunges(fronts, fps), lo, hi))
            val what = "fps $fps far $lo..$hi"
            assertEquals(6 to 0, sum.reps to sum.noReps, "$what: ${sum.noRepsByReason}")
            assertEquals(mapOf(Side.LEFT to 3, Side.RIGHT to 3), sum.repsBySide, what)
        }
    }

    @Test
    fun sameLegRepeatedFromStandingTalliesThatLeg() {
        for (front in Side.entries) for (fps in listOf(15, 30)) {
            val (sum, _) = run(LungeCoach(), dimFar(lunges(List(5) { front }, fps), 0.2f, 0.5f))
            assertEquals(5 to 0, sum.reps to sum.noReps, "front $front fps $fps: ${sum.noRepsByReason}")
            assertEquals(mapOf(front to 5), sum.repsBySide, "front $front fps $fps")
        }
    }

    @Test
    fun farLegHiddenAllSetAsTheFrontLegStillCountsAndTalliesTheFarLeg() {
        // The far (right) leg is the front leg and is reported at 0.1 the whole set: only the near (back)
        // leg is seen. Its thigh points down/back at depth, so the front leg is the far one.
        val n = 5
        for (fps in listOf(15, 30)) {
            val frames = SyntheticPose(GlyphView.SIDE, seed = 13, farVisibility = 0.1f).at(fps, 0, 1500L + n * period + 1500, 0.004) { t ->
                val l = t - 1500
                if (l < 0 || l >= n * period) stand
                else GlyphPose.lerp(stand, GlyphPose(torso = 5.0, lShoulder = 10.0, lHip = -10.0, lKnee = 85.0, rHip = 90.0, rKnee = 95.0), cycle(l, period))
            }.map { FrameOps.visibility(it, FrameOps.RIGHT_BODY, 0.1f) }
            val (sum, _) = run(LungeCoach(), frames)
            assertEquals(n to 0, sum.reps to sum.noReps, "fps $fps: ${sum.noRepsByReason}")
            assertEquals(mapOf(Side.RIGHT to n), sum.repsBySide, "fps $fps")
        }
    }

    @Test
    fun alternatingLungesWithOnePercentNoise() {
        val fronts = List(6) { if (it % 2 == 0) Side.LEFT else Side.RIGHT }
        for (fps in listOf(15, 30)) for (seed in listOf(3, 21)) {
            val (sum, _) = run(LungeCoach(), dimFar(lunges(fronts, fps, noise = 0.01, seed = seed), 0.3f, 0.6f))
            val what = "fps $fps seed $seed"
            assertEquals(6, sum.reps, "$what: ${sum.noRepsByReason}")
            assertEquals(mapOf(Side.LEFT to 3, Side.RIGHT to 3), sum.repsBySide, what)
        }
    }

    @Test
    fun walkingInPlaceIsNotALunge() {
        // A normal gait: legs swing in antiphase (thigh -20°..+30°), the swing knee bends to ~60°.
        for (fps in listOf(15, 30)) for (stride in listOf(900L, 1200L)) for ((lo, hi) in listOf(0.15f to 0.3f, 0.9f to 0.9f)) {
            val frames = SyntheticPose(GlyphView.SIDE, seed = 8).at(fps, 0, 1500 + 12_000, 0.004) { t ->
                val l = t - 1500
                if (l < 0) stand else {
                    val ph = 2 * Math.PI * (l % stride) / stride
                    val lh = 5 + 25 * Math.sin(ph)
                    val rh = 5 - 25 * Math.sin(ph)
                    val lk = 60 * maxOf(0.0, Math.sin(ph + Math.PI / 2)).let { it * it }
                    val rk = 60 * maxOf(0.0, -Math.sin(ph + Math.PI / 2)).let { it * it }
                    stand.copy(lHip = lh, rHip = rh, lKnee = lk, rKnee = rk, lShoulder = -lh, rShoulder = -rh)
                }
            }
            val (sum, states) = run(LungeCoach(), dimFar(frames, lo, hi))
            assertEquals(0 to 0, sum.reps to sum.noReps, "fps $fps stride $stride far $lo..$hi: ${sum.noRepsByReason}")
            assertTrue(states.none { it.spoken != null }, "walking spoke ${states.mapNotNull { it.spoken?.key }}")
        }
    }

    @Test
    fun fastHighKneesAreNotLunges() {
        for (fps in listOf(15, 30)) for (period in listOf(500L, 700L)) {
            val frames = SyntheticPose(GlyphView.SIDE, seed = 12).at(fps, 0, 1500 + 10_000, 0.004) { t ->
                val l = t - 1500
                if (l < 0) stand else {
                    val c = cycle(l, period)
                    if ((l / period) % 2 == 0L) stand.copy(lHip = 100 * c, lKnee = 110 * c) else stand.copy(rHip = 100 * c, rKnee = 110 * c)
                }
            }
            val (sum, _) = run(LungeCoach(), dimFar(frames, 0.2f, 0.5f))
            assertEquals(0 to 0, sum.reps to sum.noReps, "fps $fps period $period: ${sum.noRepsByReason}")
        }
    }

    @Test
    fun aLungeCoachResetForgetsTheLastFrontLeg() {
        val c = LungeCoach()
        run(c, lunges(List(3) { Side.RIGHT }, 30))
        c.reset()
        val (sum, _) = run(c, lunges(List(3) { Side.LEFT }, 30))
        assertEquals(mapOf(Side.LEFT to 3), sum.repsBySide)
    }

    // --- Squat ----------------------------------------------------------------------------------

    private val squatStand = archetypePoses("squat")[0]
    private val squatBottom = archetypePoses("squat")[1]

    @Test
    fun ordinarySquatsStillCountAtFifteenAndThirtyFps() {
        for (fps in listOf(15, 30)) for (noise in listOf(0.004, 0.01)) {
            val frames = SyntheticPose(GlyphView.SIDE, seed = 4, farVisibility = 0.4f).at(fps, 0, 1500 + 6 * 2000L + 1500, noise) { t ->
                val l = t - 1500
                if (l < 0 || l >= 12_000) squatStand else GlyphPose.lerp(squatStand, squatBottom, cycle(l, 2000))
            }
            val (sum, _) = run(SquatCoach(), frames)
            assertEquals(6, sum.reps, "fps $fps noise $noise: ${sum.noRepsByReason}")
        }
    }

    @Test
    fun twoNoisyFarKneeFramesInARowAreStillNotBothKneesBent() {
        val frames = SyntheticPose(GlyphView.SIDE, seed = 6, farVisibility = 0.9f).at(30, 0, 1500 + 12_000, 0.003) { t ->
            val l = t - 1500
            if (l < 0) squatStand else squatStand.copy(lHip = 95 * cycle(l, 1600), lKnee = 100 * cycle(l, 1600))
        }.map { f ->
            // Two frames in a row near each bottom: the far knee misplaced forward (reads bent).
            val l = f.timestampMs - 1500
            if (l >= 0 && l % 1600 in 760L..830L) FrameOps.edit(f, intArrayOf(PoseLandmark.RIGHT_KNEE)) { it.copy(x = it.x + 0.05f) } else f
        }
        val (sum, _) = run(SquatCoach(), frames)
        assertEquals(0 to 0, sum.reps to sum.noReps, "${sum.noRepsByReason}")
    }

    @Test
    fun steppingDownFromABoxWithTheFarLegDimIsNotASquat() {
        val bend = squatStand.copy(lHip = 40.0, lKnee = 85.0, rHip = 10.0, rKnee = 0.0)
        val gen = SyntheticPose(GlyphView.SIDE, seed = 5, farVisibility = 0.3f)
        val floorAnkle = gen.frame(0, squatStand)[PoseLandmark.LEFT_ANKLE].y
        val legPx = 0.5 * 560.0 * 0.95
        val box = (0.35 * legPx / 720).toFloat()
        val cycleMs = 4000L
        for (fps in listOf(15, 30)) {
            val step = 1000L / fps
            val frames = (0L until 1500L + 4 * cycleMs step step).map { t ->
                val l = t - 1500
                val c = if (l < 0) 0L else l % cycleMs
                val (pose, onBox) = when {
                    l < 0 || c < 1000 -> squatStand to 1.0
                    c < 1800 -> GlyphPose.lerp(squatStand, bend, (c - 1000) / 800.0) to 1.0
                    c < 2400 -> GlyphPose.lerp(bend, squatStand, (c - 1800) / 600.0) to 1 - (c - 1800) / 600.0
                    c < 3400 -> squatStand to 0.0
                    else -> squatStand to (c - 3400) / 600.0
                }
                val f = gen.frame(t, pose)
                val target = floorAnkle - box * onBox.toFloat()
                FrameOps.shift(f, 0.0, (target - f[PoseLandmark.LEFT_ANKLE].y).toDouble() * onBox)
            }
            val (sum, _) = run(SquatCoach(), frames)
            assertEquals(0, sum.reps, "fps $fps box step-downs counted: ${sum.traces}")
        }
    }
}
