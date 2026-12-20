package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.FrameOps
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.at
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Adversarial runs of the five rep coaches on synthetic frames: tempo, frame rate, landmark noise,
 * frame drops, timestamp glitches, corrupt landmarks, turning round, partial framing and non-exercise
 * movement. Noise is the per-landmark standard deviation as a fraction of the image height (720 px).
 */
class RepCoachStressTest {
    /** One rep exercise: its coach and a pose at depth 0..1 for rep [i] (lunges alternate legs). */
    private class Ex(val name: String, val view: GlyphView, val coach: () -> ExerciseCoach, val farVis: Float, val pose: (Double, Int) -> GlyphPose)

    private fun two(id: String): (Double, Int) -> GlyphPose = archetypePoses(id).let { (a, b) -> { d, _ -> GlyphPose.lerp(a, b, d) } }

    private val squat = Ex("squat", GlyphView.SIDE, { SquatCoach() }, 0.4f, two("squat"))
    private val push = Ex("push_up", GlyphView.SIDE, { PushUpCoach() }, 0.4f, two("push_up"))
    private val lunge = Ex("lunge", GlyphView.SIDE, { LungeCoach() }, 0.9f, archetypePoses("lunge").let { (a, b) ->
        val br = b.copy(lHip = b.rHip, lKnee = b.rKnee, rHip = b.lHip, rKnee = b.lKnee)
        ({ d: Double, i: Int -> GlyphPose.lerp(a, if (i % 2 == 0) b else br, d) })
    })
    private val bridge = Ex("glute_bridge", GlyphView.SIDE, { GluteBridgeCoach() }, 0.4f, two("bridge"))
    private val jack = Ex("jumping_jack", GlyphView.FRONT, { JumpingJackCoach() }, 0.4f, two("jump_jack"))
    private val all = listOf(squat, push, lunge, bridge, jack)

    /** 1.5 s standing, [n] cosine reps of [period] to full depth, 1.5 s standing. */
    private fun reps(e: Ex, fps: Int, period: Long, n: Int = 6, noise: Double = 0.0, seed: Int = 7, depth: Double = 1.0): List<PoseFrame> =
        SyntheticPose(e.view, seed = seed, farVisibility = e.farVis).at(fps, 0, 1500 + n * period + 1500, noise) { t ->
            val l = t - 1500
            if (l < 0 || l >= n * period) e.pose(0.0, 0) else e.pose(depth * cycle(l, period), (l / period).toInt())
        }

    private fun run(e: Ex, frames: List<PoseFrame>): Pair<SessionSummary, List<CoachState>> {
        val s = CoachSession(e.coach())
        val states = frames.map(s::update)
        return s.summary() to states
    }

    private fun assertExact(e: Ex, frames: List<PoseFrame>, n: Int, what: String) {
        val (sum, _) = run(e, frames)
        assertEquals(n to 0, sum.reps to sum.noReps, "${e.name} $what: ${sum.noRepsByReason}")
    }

    // --- Tempo × frame rate × noise envelope ---------------------------------------------------

    /** Envelope each counter must meet exactly (6 reps, 0 no-reps) over 4 noise seeds. */
    private fun envelope(e: Ex, fps: Int, periods: List<Long>, noises: List<Double>) {
        for (p in periods) for (j in noises) for (seed in 1..4) assertExact(e, reps(e, fps, p, noise = j, seed = seed), 6, "fps=$fps period=$p noise=$j seed=$seed")
    }

    @Test
    fun squatCountsFastToSlowRepsAtEveryFrameRate() {
        envelope(squat, 15, listOf(800, 1000, 2000, 5000), listOf(0.0, 0.005, 0.01))
        envelope(squat, 30, listOf(600, 1000, 2000, 5000), listOf(0.0, 0.005, 0.01))
        envelope(squat, 60, listOf(600, 1000, 2000, 5000), listOf(0.0, 0.005, 0.01))
        envelope(squat, 15, listOf(600), listOf(0.0, 0.005))
    }

    @Test
    fun pushUpCountsFastToSlowRepsAtEveryFrameRate() {
        envelope(push, 15, listOf(1500, 2000, 5000), listOf(0.0, 0.005, 0.01))
        envelope(push, 15, listOf(800, 1000), listOf(0.0, 0.005))
        envelope(push, 30, listOf(600, 1000, 2000, 5000), listOf(0.0, 0.005, 0.01))
        envelope(push, 60, listOf(800, 1000, 2000, 5000), listOf(0.0, 0.005, 0.01))
    }

    @Test
    fun lungeCountsFastToSlowRepsAtEveryFrameRate() {
        envelope(lunge, 15, listOf(800, 1000, 2000, 5000), listOf(0.0, 0.005, 0.01))
        envelope(lunge, 30, listOf(600, 1000, 2000, 5000), listOf(0.0, 0.005, 0.01))
        envelope(lunge, 60, listOf(600, 1000, 2000, 5000), listOf(0.0, 0.005, 0.01))
        val (sum, _) = run(lunge, reps(lunge, 30, 1500, noise = 0.005))
        assertEquals(mapOf(app.klabs.kinetry.core.geom.Side.LEFT to 3, app.klabs.kinetry.core.geom.Side.RIGHT to 3), sum.repsBySide)
    }

    @Test
    fun bridgeCountsNormalToSlowRepsAtEveryFrameRate() {
        envelope(bridge, 15, listOf(2000, 3000, 5000), listOf(0.0, 0.005, 0.01))
        envelope(bridge, 15, listOf(1500), listOf(0.0, 0.005))
        envelope(bridge, 30, listOf(1500, 2000, 5000), listOf(0.0, 0.005, 0.01))
        envelope(bridge, 60, listOf(1000, 2000, 5000), listOf(0.0, 0.005, 0.01))
    }

    @Test
    fun jumpingJackCountsSteadyRepsAtEveryFrameRate() {
        envelope(jack, 15, listOf(1500, 2000, 5000), listOf(0.0, 0.005))
        for (fps in listOf(30, 60)) envelope(jack, fps, listOf(1500, 2000, 5000), listOf(0.0, 0.005, 0.01))
        for (fps in listOf(15, 30, 60)) envelope(jack, fps, listOf(1000), listOf(0.0))
    }

    @Ignore("BUG: jumping jacks at a normal 0.6-0.8 s tempo count 1 of 6; feet never read fully closed (rest = 0.0 exactly, feet filter beta/100), so each rep is a silent LOCKOUT no-rep")
    @Test
    fun jumpingJackCountsAtNormalTempo() {
        for (fps in listOf(30, 60)) for (p in listOf(600L, 700L, 800L)) assertExact(jack, reps(jack, fps, p, n = 10), 10, "fps=$fps period=$p")
        // Same root cause: at a 1.5 s tempo, losing 30% of frames already turns a rep into LOCKOUT.
        assertExact(jack, FrameOps.drop(reps(jack, 30, 1500, noise = 0.005), 0.3, seed = 11), 6, "drop 0.3")
    }

    // --- Movement shapes -----------------------------------------------------------------------

    @Test
    fun bouncingAtTheBottomCountsOnce() {
        for (e in listOf(squat, push, lunge)) {
            // Down in 0.8 s, 2 s of small bounces between 85% and 100% depth, up in 0.8 s, 0.4 s standing.
            val frames = SyntheticPose(e.view, seed = 5, farVisibility = e.farVis).at(30, 0, 1500 + 3 * 4000 + 1500, 0.005) { t ->
                val l = t - 1500
                if (l < 0 || l >= 3 * 4000) e.pose(0.0, 0) else {
                    val p = l % 4000
                    val i = (l / 4000).toInt()
                    when {
                        p < 800 -> e.pose(p / 800.0, i)
                        p < 2800 -> e.pose(0.85 + 0.15 * (0.5 + 0.5 * cos((p - 800) / 2000.0 * 2 * Math.PI * 4)), i)
                        p < 3600 -> e.pose((3600 - p) / 800.0, i)
                        else -> e.pose(0.0, i)
                    }
                }
            }
            assertExact(e, frames, 3, "bounce")
        }
    }

    @Test
    fun deepBouncesThatStayBelowTheStartLineCountOnce() {
        // Bounces between 70% and 100% depth (knee ≈ 112°…85°) never come back past the 140° start line.
        val frames = SyntheticPose(GlyphView.SIDE, seed = 5).at(30, 0, 1500 + 3 * 4000 + 1500, 0.005) { t ->
            val l = t - 1500
            if (l < 0 || l >= 3 * 4000) squat.pose(0.0, 0) else {
                val p = l % 4000
                when {
                    p < 800 -> squat.pose(p / 800.0, 0)
                    p < 2800 -> squat.pose(0.7 + 0.3 * (0.5 + 0.5 * cos((p - 800) / 2000.0 * 2 * Math.PI * 3)), 0)
                    p < 3600 -> squat.pose((3600 - p) / 800.0, 0)
                    else -> squat.pose(0.0, 0)
                }
            }
        }
        assertExact(squat, frames, 3, "deep bounce")
    }

    @Test
    fun pausingTenSecondsAtTheTopBetweenRepsStillCounts() {
        for (e in all) {
            val period = if (e === jack) 1000L else 1500L
            val block = period + 10_000
            val frames = SyntheticPose(e.view, seed = 5, farVisibility = e.farVis).at(30, 0, 1500 + 3 * block, 0.005) { t ->
                val l = t - 1500
                val k = (l / block).toInt()
                val p = l - k * block
                if (l < 0 || p >= period) e.pose(0.0, k) else e.pose(cycle(p, period), k)
            }
            assertExact(e, frames, 3, "10 s pauses")
        }
    }

    @Test
    fun restingElevenSecondsAtTheBottomIsTooSlowNotARep() {
        val frames = SyntheticPose(GlyphView.SIDE, seed = 5).at(30, 0, 16_000, 0.005) { t ->
            when {
                t < 1500 -> squat.pose(0.0, 0)
                t < 2300 -> squat.pose((t - 1500) / 800.0, 0)
                t < 13_300 -> squat.pose(1.0, 0)
                t < 14_100 -> squat.pose((14_100 - t) / 800.0, 0)
                else -> squat.pose(0.0, 0)
            }
        }
        val (sum, states) = run(squat, frames)
        assertEquals(0, sum.reps)
        assertEquals(mapOf(NoRepReason.TOO_SLOW to 1), sum.noRepsByReason)
        // A slow rep gets no tempo cue ("Slow it down" would be wrong).
        assertTrue(states.none { it.cue?.key == CueKey.SLOW_DOWN.key })
    }

    // --- Not exercising ------------------------------------------------------------------------

    @Test
    fun standingStillForAMinuteCountsNothing() {
        for (e in all) for (j in listOf(0.005, 0.01)) {
            val frames = SyntheticPose(e.view, seed = 5, farVisibility = e.farVis).at(30, 0, 60_000, j) { e.pose(0.0, 0) }
            val (sum, states) = run(e, frames)
            assertEquals(0 to 0, sum.reps to sum.noReps, "${e.name} noise $j")
            assertTrue(states.drop(1).all { it.spoken == null }, "${e.name} noise $j spoke ${states.mapNotNull { it.spoken?.key }}")
        }
    }

    @Test
    fun walkingTowardTheCameraCountsNothing() {
        for (e in listOf(squat, jack)) {
            // Standing figure growing from 50% to 110% of its size over 8 s (walking up to the phone).
            val frames = SyntheticPose(e.view, seed = 5).at(30, 0, 8000, 0.005) { e.pose(0.0, 0) }
                .mapIndexed { i, f -> FrameOps.scale(f, 0.5 + 0.6 * i / 240.0) }
            val (sum, _) = run(e, frames)
            assertEquals(0 to 0, sum.reps to sum.noReps, e.name)
        }
    }

    /** Side-view walking gait: hips swing ±25°, the swing knee bends up to 60° (interior ≈ 120°). */
    private fun gait(t: Long): GlyphPose {
        val stand = archetypePoses("squat")[0]
        val ph = 2 * Math.PI * t / 1100.0
        fun knee(p: Double) = if (sin(p) > 0) 60 * sin(p) else 5.0
        val lh = 25 * sin(ph)
        return stand.copy(lHip = lh, rHip = -lh, lKnee = knee(ph + 1.2), rKnee = knee(ph + 1.2 + Math.PI), lShoulder = -lh * 0.8, rShoulder = lh * 0.8)
    }

    @Test
    fun walkingPastTheCameraNeverCountsReps() {
        for (e in listOf(squat, lunge)) {
            val (sum, _) = run(e, SyntheticPose(GlyphView.SIDE, seed = 5, farVisibility = 0.9f).at(30, 0, 20_000, 0.005) { gait(it) })
            assertEquals(0, sum.reps, e.name)
        }
    }

    @Ignore("BUG: walking side-on past the camera (swing knee ~120°) logs a DEPTH no-rep every stride (squat 17, lunge 35 in 20 s) and speaks 'Go a bit lower'")
    @Test
    fun walkingPastTheCameraLogsNoNoReps() {
        for (e in listOf(squat, lunge)) {
            val (sum, states) = run(e, SyntheticPose(GlyphView.SIDE, seed = 5, farVisibility = 0.9f).at(30, 0, 20_000, 0.005) { gait(it) })
            assertEquals(0, sum.noReps, "${e.name}: ${sum.noRepsByReason}")
            assertTrue(states.none { it.cue?.key == CueKey.GO_LOWER.key }, e.name)
        }
    }

    // --- Turning round, visibility and framing -------------------------------------------------

    @Test
    fun facingTheOtherWayCountsTheSame() {
        for (e in all) assertExact(e, reps(e, 30, 1500, noise = 0.005).map(FrameOps::turnAround), 6, "turned round")
    }

    @Test
    fun turningRoundMidSetKeepsCounting() {
        for (e in listOf(squat, push, lunge, bridge)) {
            // Turns round at the top between rep 3 and rep 4.
            val frames = reps(e, 30, 1500, noise = 0.005).map { if (it.timestampMs >= 1500 + 3 * 1500) FrameOps.turnAround(it) else it }
            assertExact(e, frames, 6, "turned mid-set")
        }
    }

    @Test
    fun nearSideVisibilityFlickerDoesNotChangeTheCount() {
        val r = Random(1)
        for (e in listOf(squat, push, bridge)) {
            // 30% of frames: the near side drops to 0.2 visibility (far side is 0.4, also unusable).
            val dim = reps(e, 30, 1500, noise = 0.005).map { if (r.nextDouble() < 0.3) FrameOps.visibility(it, FrameOps.LEFT_BODY, 0.2f) else it }
            assertExact(e, dim, 6, "near flicker")
        }
        // With a well-seen far side, half the frames flickering on the near side still count every rep.
        val clearFar = SyntheticPose(GlyphView.SIDE, seed = 5, farVisibility = 0.9f).at(30, 0, 1500 + 6 * 1500 + 1500, 0.005) { t ->
            val l = t - 1500
            if (l < 0 || l >= 6 * 1500) squat.pose(0.0, 0) else squat.pose(cycle(l, 1500), 0)
        }.map { if (r.nextDouble() < 0.5) FrameOps.visibility(it, FrameOps.LEFT_BODY, 0.2f) else it }
        assertExact(squat, clearFar, 6, "far side carries")
    }

    @Test
    fun steppingPartlyOutOfFrameBrieflyKeepsTheRep() {
        // Rep 3 (1.5 s): the body is pushed out of frame for 300 ms on the way down (before the bottom).
        val frames = reps(squat, 30, 1500, noise = 0.005).map {
            val l = it.timestampMs - 1500
            if (l in (2 * 1500 + 250)..(2 * 1500 + 550)) FrameOps.shift(it, 0.6, 0.0) else it
        }
        assertExact(squat, frames, 6, "300 ms out of frame")
    }

    @Test
    fun leavingTheFrameForLongerThanTheGapAbandonsOnlyThatRep() {
        val frames = reps(squat, 30, 1500, noise = 0.005).map {
            val l = it.timestampMs - 1500
            if (l in (2 * 1500 + 500)..(2 * 1500 + 1300)) FrameOps.shift(it, 0.6, 0.0) else it
        }
        val (sum, states) = run(squat, frames)
        assertEquals(5 to 0, sum.reps to sum.noReps, "abandoned reps are neither reps nor no-reps")
        assertTrue(states.any { it.event is RepEvent.Abandoned })
    }

    @Test
    fun feetCutOffByTheFrameEdgeCountsNothingAndSaysStepBack() {
        val frames = reps(squat, 30, 1500, noise = 0.005).map { FrameOps.shift(it, 0.0, 0.06) }
        val (sum, states) = run(squat, frames)
        assertEquals(0 to 0, sum.reps to sum.noReps)
        assertTrue(states.all { it.framing == FramingStatus.STEP_BACK && it.cue?.key == FramingStatus.STEP_BACK.key })
    }

    // --- Frame delivery ------------------------------------------------------------------------

    @Test
    fun droppedFramesDoNotChangeTheCount() {
        for (e in listOf(squat, push, lunge)) for (p in listOf(0.1, 0.3, 0.5)) {
            assertExact(e, FrameOps.drop(reps(e, 30, 1500, noise = 0.005), p, seed = 11), 6, "drop $p")
        }
        // Bridges have the narrowest dead band (140/150/165°); half the frames lost is too much for them.
        for (p in listOf(0.1, 0.3)) assertExact(bridge, FrameOps.drop(reps(bridge, 30, 1500, noise = 0.005), p, seed = 11), 6, "drop $p")
        // Jacks: see jumpingJackCountsAtNormalTempo; 30% drops already lose a rep to LOCKOUT.
        assertExact(jack, FrameOps.drop(reps(jack, 30, 1500, noise = 0.005), 0.1, seed = 11), 6, "drop 0.1")
    }

    @Test
    fun duplicatedFramesDoNotDoubleCount() {
        for (e in all) {
            val period = 1500L
            val dup = reps(e, 30, period, noise = 0.005).flatMap { listOf(it, it) }
            assertExact(e, dup, 6, "every frame twice")
            // Two different noisy frames with the same timestamp (a re-delivered timestamp). A repeated
            // timestamp restarts the One Euro filter at the raw value, so this is effectively unsmoothed.
            val a = reps(e, 30, period, noise = 0.005, seed = 1)
            val b = reps(e, 30, period, noise = 0.005, seed = 2)
            assertExact(e, a.zip(b).flatMap { listOf(it.first, it.second) }, 6, "same timestamp, different frames")
        }
    }

    @Test
    fun irregularTimestampsDoNotChangeTheCount() {
        val r = Random(4)
        for (e in all) {
            val base = reps(e, 30, 1500, noise = 0.005)
            // ±20 ms alternating jitter (non-monotonic pairs) and random 10–60 ms frame spacing.
            assertExact(e, base.mapIndexed { i, f -> FrameOps.at(f, f.timestampMs + if (i % 2 == 0) 20 else -20) }, 6, "jittered timestamps")
            var t = 0L
            val irregular = base.map { f -> FrameOps.at(f, t).also { t += r.nextLong(10, 60) } }
            val (sum, _) = run(e, irregular)
            assertTrue(sum.reps >= 5 && sum.noReps <= 1, "${e.name} irregular spacing: ${sum.reps}/${sum.noReps}")
        }
    }

    @Test
    fun occasionalBackwardsTimestampsDoNotChangeTheCount() {
        for (e in listOf(squat, push, bridge)) {
            val glitched = reps(e, 30, 1500, noise = 0.005).mapIndexed { i, f -> if (i % 7 == 3) FrameOps.at(f, f.timestampMs - 500) else f }
            assertExact(e, glitched, 6, "backwards every 7th frame")
        }
    }

    // --- Corrupt landmarks ---------------------------------------------------------------------

    @Test
    fun nanInfiniteAndOutOfRangeLandmarksAreTreatedAsHidden() {
        val knees = intArrayOf(23, 24, 25, 26, 27, 28)
        val corrupt: List<(app.klabs.kinetry.core.pose.Landmark) -> app.klabs.kinetry.core.pose.Landmark> = listOf(
            { it.copy(x = Float.NaN, y = Float.NaN) },
            { it.copy(x = Float.POSITIVE_INFINITY) },
            { it.copy(y = Float.NEGATIVE_INFINITY) },
            { it.copy(y = 1.4f) },
            { it.copy(x = -0.3f) },
            { it.copy(visibility = Float.NaN) },
            { it.copy(visibility = 7f, x = Float.NaN) },
        )
        for (e in listOf(squat, lunge, bridge)) for ((k, c) in corrupt.withIndex()) {
            val frames = reps(e, 30, 1500, noise = 0.005).mapIndexed { i, f -> if (i % 5 == 0) FrameOps.edit(f, knees, c) else f }
            val (sum, states) = run(e, frames)
            assertEquals(6 to 0, sum.reps to sum.noReps, "${e.name} corruption #$k")
            assertTrue(states.all { s -> s.keyAngle == null || s.keyAngle!!.isFinite() }, "${e.name} corruption #$k leaked a non-finite angle")
        }
    }

    @Test
    fun aFrameOfAllNanLandmarksIsHarmless() {
        val frames = reps(squat, 30, 1500, noise = 0.005).mapIndexed { i, f ->
            if (i % 9 == 4) FrameOps.edit(f, IntArray(33) { it }) { it.copy(x = Float.NaN, y = Float.NaN, z = Float.NaN, visibility = Float.NaN, presence = Float.NaN) } else f
        }
        val (sum, states) = run(squat, frames)
        assertEquals(6 to 0, sum.reps to sum.noReps)
        assertTrue(states.all { it.keyAngle?.isFinite() ?: true })
    }
}
