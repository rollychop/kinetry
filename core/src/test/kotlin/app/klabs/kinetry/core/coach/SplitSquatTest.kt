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
 * Split squat and lunge counting as seen on a real phone (side view, far leg dim and flickering),
 * plus the squat review follow-ups (box step-down, one-frame "both knees bent").
 */
class SplitSquatTest {
    private fun run(coach: ExerciseCoach, frames: List<PoseFrame>): Pair<SessionSummary, List<CoachState>> {
        val s = CoachSession(coach)
        val states = frames.map(s::update)
        return s.summary() to states
    }

    /** Split stance at the top: feet apart, both knees nearly straight. Left = near leg in the synthetic view. */
    private fun top(front: Side) = GlyphPose(torso = 3.0, lHip = 25.0, lKnee = 5.0, rHip = -25.0, rKnee = 5.0).let { if (front == Side.LEFT) it else it.swapLegs() }

    /** Bottom with the front knee at [frontKnee]° (interior) and the back knee 15° straighter. */
    private fun bottom(front: Side, frontKnee: Double) =
        GlyphPose(torso = 5.0, lShoulder = 10.0, lHip = 90.0, lKnee = 180 - frontKnee, rHip = -10.0, rKnee = 180 - (frontKnee + 15))
            .let { if (front == Side.LEFT) it else it.swapLegs() }

    private fun GlyphPose.swapLegs() = copy(lHip = rHip, lKnee = rKnee, rHip = lHip, rKnee = lKnee)

    private val bottoms = listOf(70.0, 85.0, 100.0, 78.0, 92.0, 96.0)
    private val period = 2200L

    /** 1.5 s in the split stance, one rep per bottom in [bottoms], 1.5 s at the top. */
    private fun splitSquats(front: Side, fps: Int, seed: Int = 9): List<PoseFrame> {
        val n = bottoms.size
        return SyntheticPose(GlyphView.SIDE, seed = seed, farVisibility = 0.3f).at(fps, 0, 1500L + n * period + 1500, 0.004) { t ->
            val l = t - 1500
            if (l < 0 || l >= n * period) top(front) else GlyphPose.lerp(top(front), bottom(front, bottoms[(l / period).toInt()]), cycle(l, period))
        }
    }

    /** Far (right) leg visibility per frame: uniform in [lo, hi], as MediaPipe reports a hidden far leg. */
    private fun dimFar(frames: List<PoseFrame>, lo: Float, hi: Float, seed: Int = 4): List<PoseFrame> {
        val rng = Random(seed)
        return frames.map { FrameOps.visibility(it, FrameOps.RIGHT_BODY, lo + (hi - lo) * rng.nextFloat()) }
    }

    @Test
    fun splitSquatCountsEveryRepOnTheFrontLegWithTheFarLegDim() {
        for (front in Side.entries) for (fps in listOf(15, 30)) for ((lo, hi) in listOf(0.15f to 0.3f, 0.3f to 0.3f, 0.2f to 0.5f)) {
            val (sum, states) = run(LungeCoach(), dimFar(splitSquats(front, fps), lo, hi))
            val what = "front $front fps $fps far $lo..$hi"
            assertEquals(bottoms.size to 0, sum.reps to sum.noReps, "$what: ${sum.noRepsByReason}")
            assertEquals(mapOf(front to bottoms.size), sum.repsBySide, what)
            assertTrue(states.none { it.spoken?.key == CueKey.GO_LOWER.key }, "$what said go lower")
        }
    }

    @Test
    fun splitSquatWithTheFarLegHiddenCountsOnTheNearFrontLeg() {
        for (fps in listOf(15, 30)) {
            val frames = splitSquats(Side.LEFT, fps).map { FrameOps.visibility(it, FrameOps.RIGHT_BODY, 0.1f) }
            val (sum, _) = run(LungeCoach(), frames)
            assertEquals(bottoms.size to 0, sum.reps to sum.noReps, "fps $fps: ${sum.noRepsByReason}")
            assertEquals(mapOf(Side.LEFT to bottoms.size), sum.repsBySide, "fps $fps")
        }
    }

    @Test
    fun splitSquatTurnedRoundCountsTheOtherLeg() {
        val (sum, _) = run(LungeCoach(), dimFar(splitSquats(Side.LEFT, 30), 0.15f, 0.3f).map(FrameOps::turnAround))
        assertEquals(bottoms.size, sum.reps)
        // Turned round, the anatomical legs swap: the right leg is now the (near) front leg.
        assertEquals(mapOf(Side.RIGHT to bottoms.size), sum.repsBySide)
    }

    @Test
    fun splitSquatSwitchingLegsMidSessionTalliesEachLeg() {
        val n = 3
        val gen = SyntheticPose(GlyphView.SIDE, seed = 5, farVisibility = 0.3f)
        val setA = 1500L + n * period
        val swap = setA + 1500
        val end = swap + 1500 + n * period + 1500
        val stand = archetypePoses("lunge")[0]
        val frames = gen.at(30, 0, end, 0.004) { t ->
            when {
                t < 1500 -> top(Side.LEFT)
                t < setA -> GlyphPose.lerp(top(Side.LEFT), bottom(Side.LEFT, 80.0), cycle(t - 1500, period))
                t < setA + 750 -> GlyphPose.lerp(top(Side.LEFT), stand, (t - setA) / 750.0)
                t < swap -> GlyphPose.lerp(stand, top(Side.RIGHT), (t - setA - 750) / 750.0)
                t < swap + 1500 -> top(Side.RIGHT)
                t < swap + 1500 + n * period -> GlyphPose.lerp(top(Side.RIGHT), bottom(Side.RIGHT, 80.0), cycle(t - swap - 1500, period))
                else -> top(Side.RIGHT)
            }
        }
        val (sum, _) = run(LungeCoach(), dimFar(frames, 0.15f, 0.3f))
        assertEquals(2 * n to 0, sum.reps to sum.noReps, "${sum.noRepsByReason}")
        assertEquals(mapOf(Side.LEFT to n, Side.RIGHT to n), sum.repsBySide)
    }

    @Test
    fun marchingAndWalkingNeverCountAsLunges() {
        val stand = archetypePoses("squat")[0]
        for ((lo, hi) in listOf(0.15f to 0.3f, 0.9f to 0.9f)) for (period in listOf(1000L, 1600L)) {
            val march = SyntheticPose(GlyphView.SIDE, seed = 6).at(30, 0, 1500 + 12_000, 0.004) { t ->
                val l = t - 1500
                if (l < 0) stand else {
                    val c = cycle(l, period)
                    if ((l / period) % 2 == 0L) stand.copy(lHip = 95 * c, lKnee = 100 * c) else stand.copy(rHip = 95 * c, rKnee = 100 * c)
                }
            }
            val (sum, states) = run(LungeCoach(), dimFar(march, lo, hi))
            assertEquals(0 to 0, sum.reps to sum.noReps, "march far $lo..$hi period $period: ${sum.noRepsByReason}")
            assertTrue(states.none { it.spoken != null }, "march spoke ${states.mapNotNull { it.spoken?.key }}")
        }
    }

    // --- Squat review follow-ups ----------------------------------------------------------------------

    @Test
    fun steppingDownFromABoxIsNotASquat() {
        val stand = archetypePoses("squat")[0]
        // Near (left) leg stays on the box and bends to ~95°; the far leg reaches down to the floor.
        val bend = stand.copy(lHip = 40.0, lKnee = 85.0, rHip = 10.0, rKnee = 0.0)
        val gen = SyntheticPose(GlyphView.SIDE, seed = 3, farVisibility = 0.9f)
        val floorAnkle = gen.frame(0, stand)[PoseLandmark.LEFT_ANKLE].y
        val legPx = 0.5 * 560.0 * 0.95
        val box = (0.3 * legPx / 720).toFloat() // a box about 0.3 leg lengths (~25 cm) high
        val cycleMs = 4000L
        val frames = (0L until 1500L + 4 * cycleMs step 33).map { t ->
            val l = t - 1500
            val c = if (l < 0) 0L else l % cycleMs
            // 0–1000 on the box, 1000–1800 step down (near knee bends), 1800–2400 near foot comes down,
            // 2400–3400 stand on the floor, 3400–4000 step back up (straight legs).
            val (pose, onBox) = when {
                l < 0 || c < 1000 -> stand to 1.0
                c < 1800 -> GlyphPose.lerp(stand, bend, (c - 1000) / 800.0) to 1.0
                c < 2400 -> GlyphPose.lerp(bend, stand, (c - 1800) / 600.0) to 1 - (c - 1800) / 600.0
                c < 3400 -> stand to 0.0
                else -> stand to (c - 3400) / 600.0
            }
            val f = gen.frame(t, pose)
            // Lift the figure so the near ankle stands on the box (blend to the floor as it comes down).
            val target = floorAnkle - box * onBox.toFloat()
            FrameOps.shift(f, 0.0, (target - f[PoseLandmark.LEFT_ANKLE].y).toDouble() * onBox + 0.0 * (1 - onBox))
        }
        val (sum, states) = run(SquatCoach(), frames)
        assertEquals(0, sum.reps, "box step-downs counted: ${sum.traces}")
        assertTrue(states.none { it.spoken?.key == CueKey.GO_LOWER.key })
    }

    @Test
    fun oneNoisyFarKneeFrameIsNotBothKneesBent() {
        val stand = archetypePoses("squat")[0]
        val frames = SyntheticPose(GlyphView.SIDE, seed = 6, farVisibility = 0.9f).at(30, 0, 1500 + 12_000, 0.003) { t ->
            val l = t - 1500
            if (l < 0) stand else {
                val c = cycle(l, 1600)
                // Near knee to ~80° with the thigh up; one frame near the bottom also bends the far knee.
                stand.copy(lHip = 95 * c, lKnee = 100 * c)
            }
        }.map { f ->
            // One frame near each bottom: the far knee is misplaced forward, reading ~130°.
            val l = f.timestampMs - 1500
            if (l >= 0 && l % 1600 in 780L..812L) FrameOps.edit(f, intArrayOf(PoseLandmark.RIGHT_KNEE)) { it.copy(x = it.x + 0.05f) } else f
        }
        val (sum, states) = run(SquatCoach(), frames)
        assertEquals(0 to 0, sum.reps to sum.noReps, "${sum.noRepsByReason}")
        assertTrue(states.none { it.spoken != null })
    }
}
