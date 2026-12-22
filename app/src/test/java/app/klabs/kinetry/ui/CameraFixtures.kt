package app.klabs.kinetry.ui

import app.klabs.kinetry.camera.CoachFeed
import app.klabs.kinetry.camera.CoachPipeline
import app.klabs.kinetry.camera.Landmarker
import app.klabs.kinetry.camera.PoseResult
import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.glyph.GlyphPoint
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.run
import app.klabs.kinetry.ui.camera.CoachUi
import java.util.concurrent.Executor

/**
 * Camera coach states for the screenshot tests: synthetic landmark frames (portrait 720×960, as a
 * phone held upright delivers them) run through the real pipeline and coach, stopped at a chosen moment.
 */
object CameraFixtures {
    private const val W = 720
    private const val H = 960

    private class Echo(private val p: CoachPipeline<PoseFrame>) : Landmarker<PoseFrame> {
        override fun detectAsync(input: PoseFrame, timestampMs: Long) =
            p.onResult(PoseResult(timestampMs, input.landmarks, input.width, input.height, 31))
        override fun close() = Unit
    }

    /**
     * The pipeline after [frames] (raised by [raise] of the image height, as a person standing mid-frame
     * would be; the synthetic figure stands on the bottom edge). [live] skips setup; [until] stops at
     * the first published state it accepts.
     */
    private fun run(
        exercise: Exercise, frames: List<PoseFrame>, live: Boolean = true, oneSided: Boolean = false,
        raise: Float = RAISE, until: ((CoachFeed) -> Boolean)? = null, shiftX: Float = 0f,
    ): CoachPipeline<PoseFrame> {
        var now = 0L
        val p = CoachPipeline<PoseFrame>(
            Coaches.session(exercise.camera!!), Executor { it.run() }, { now }, oneSided = oneSided, holdTargetSec = 30, spec = exercise.camera,
        )
        p.attach(Echo(p))
        if (live) p.startNow()
        for (f0 in frames) {
            val f = if ((raise == 0f && shiftX == 0f) || f0.isEmpty) f0 else f0.copy(landmarks = f0.landmarks.map { it.copy(x = it.x + shiftX, y = it.y - raise) })
            now = f.timestampMs
            p.offer(f.timestampMs) { f }
            if (until != null && until(p.feed.value)) break
        }
        return p
    }

    private const val RAISE = 0.24f

    private fun side(scale: Double = 500.0, jitter: Double = 1.0) = SyntheticPose(GlyphView.SIDE, jitterPx = jitter, width = W, height = H, scalePx = scale)
    private fun front(scale: Double = 500.0) = SyntheticPose(GlyphView.FRONT, jitterPx = 1.0, width = W, height = H, scalePx = scale)

    private val squatPoses = archetypePoses("squat")
    private fun squat(t: Double) = GlyphPose.lerp(squatPoses[0], squatPoses[1], t)
    private fun leaning(t: Double) = GlyphPose.lerp(squatPoses[0], squatPoses[1].copy(torso = 62.0, lShoulder = 150.0, rShoulder = 150.0), t)
    private const val PERIOD = 1500L

    /** Standing, then reps at [depths], then [tailMs] into one more rep toward [tailDepth]. */
    private fun squatFrames(depths: List<Double>, tailMs: Long = 0, tailDepth: Double = 0.95, pose: (Double) -> GlyphPose = ::squat, gen: SyntheticPose = side()): List<PoseFrame> {
        val stand = 1000L
        val total = stand + depths.size * PERIOD + tailMs
        return gen.run(0, total, { t ->
            val local = t - stand
            when {
                local < 0 -> pose(0.0)
                local < depths.size * PERIOD -> pose(depths[(local / PERIOD).toInt()] * cycle(local % PERIOD, PERIOD))
                else -> pose(tailDepth * cycle(local - depths.size * PERIOD, PERIOD))
            }
        })
    }

    fun ui(repo: ContentRepository, id: String, feed: CoachFeed, repTarget: Int? = 10, hold: Int? = null) = CoachUi(
        exercise = repo.exercise(id)!!, spec = repo.exercise(id)!!.camera!!, feed = feed,
        repTarget = if (hold == null) repTarget else null, holdTargetSec = hold,
    )

    /** Setup, someone too close: head out of frame. */
    fun setupNotFramed(): CoachFeed = run(squatEx, side(scale = 1250.0).run(0, 1500, { squat(0.0) }), live = false, raise = 0f).feed.value

    /** Setup for a front-view move (jumping jack), standing too close: feet out of frame. */
    fun setupNotFramedFront(): CoachFeed = run(
        jackEx, front(scale = 1100.0).run(0, 1500, { archetypePoses("jump_jack")[0] }), live = false, raise = -0.06f,
    ).feed.value

    /** Setup, framed long enough: the countdown at 2. */
    fun setupCountdown(): CoachFeed = run(squatEx, side().run(0, 2400, { squat(0.0) }), live = false).feed.value

    /** Seven clean reps, then most of the way down the eighth. */
    fun squatMidRep(): CoachFeed = run(squatEx, squatFrames(listOf(0.95, 0.95, 0.95, 0.95, 0.95, 0.95, 0.95), tailMs = 560)).feed.value

    /** Leaning too far: "Chest up" with the hip flagged. */
    fun squatLean(): CoachFeed {
        // Two good reps, then leaning: "Chest up" on the third.
        val stand = 1000L
        val frames = side().run(0, stand + 5 * PERIOD, { t ->
            val local = t - stand
            if (local < 0) squat(0.0) else {
                val d = 0.95 * cycle(local % PERIOD, PERIOD)
                if (local < 2 * PERIOD) squat(d) else leaning(d)
            }
        })
        return run(
            squatEx, frames,
            until = { f -> f.state?.cue?.key == app.klabs.kinetry.core.coach.CueKey.CHEST_UP.key && (f.state?.keyAngle ?: 180.0) < 120.0 },
        ).feed.value
    }

    /** Leaning too far, filmed in landscape (960×720): "Chest up" with the hip flagged beside the side rail. */
    fun squatLeanLandscape(): CoachFeed {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0, width = 960, height = 720, scalePx = 400.0)
        val stand = 1000L
        val frames = gen.run(0, stand + 5 * PERIOD, { t ->
            val local = t - stand
            if (local < 0) squat(0.0) else {
                val d = 0.95 * cycle(local % PERIOD, PERIOD)
                if (local < 2 * PERIOD) squat(d) else leaning(d)
            }
        })
        return run(
            squatEx, frames, raise = 0.12f,
            until = { f -> f.state?.cue?.key == app.klabs.kinetry.core.coach.CueKey.CHEST_UP.key && (f.state?.keyAngle ?: 180.0) < 120.0 },
        ).feed.value
    }

    /** [squatLeanLandscape] with the person right of centre in the (mirrored) preview: the rail moves to the left. */
    fun squatLeanLandscapeRight(): CoachFeed {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0, width = 960, height = 720, scalePx = 400.0)
        val stand = 1000L
        val frames = gen.run(0, stand + 5 * PERIOD, { t ->
            val local = t - stand
            if (local < 0) squat(0.0) else {
                val d = 0.95 * cycle(local % PERIOD, PERIOD)
                if (local < 2 * PERIOD) squat(d) else leaning(d)
            }
        })
        return run(
            squatEx, frames, raise = 0.12f, shiftX = -0.24f,
            until = { f -> f.state?.cue?.key == app.klabs.kinetry.core.coach.CueKey.CHEST_UP.key && (f.state?.keyAngle ?: 180.0) < 120.0 },
        ).feed.value
    }

    /** Tracking lost (dim light): the dashed skeleton and PAUSED. */
    fun squatPaused(): CoachFeed {
        val gen = side()
        val good = squatFrames(listOf(0.95, 0.95, 0.95))
        val dark = gen.run(good.last().timestampMs + 33, 1500, { squat(0.1) }, visibility = { 0.38f })
        return run(squatEx, good + dark).feed.value
    }

    /** Two reps, then a shallow one just flagged. */
    fun squatNoRep(): CoachFeed = run(squatEx, squatFrames(listOf(0.95, 0.95, 0.95, 0.95, 0.5), tailMs = 100)).feed.value

    /** A forearm plank held about 24 s. */
    fun plank(): CoachFeed {
        val p0 = GlyphPose.sym(torso = 77.0, shoulder = 77.0, elbow = 90.0)
        val gen = side(scale = 380.0)
        return run(plankEx, gen.run(0, 25_000, { p0 }, GlyphPoint.L_ELBOW to GlyphPoint.L_ANKLE), raise = 0.3f).feed.value
    }

    /** Seven reps and most of the eighth, filmed in landscape (960×720). */
    fun squatLandscape(): CoachFeed {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0, width = 960, height = 720, scalePx = 400.0)
        return run(squatEx, squatFrames(listOf(0.95, 0.95, 0.95, 0.95, 0.95, 0.95, 0.95), tailMs = 560, gen = gen), raise = 0.12f).feed.value
    }

    /** Tree pose on the right leg, about 12 s. */
    fun tree(): CoachFeed = run(treeEx, front().run(0, 13_000, { archetypePoses("tree")[1] }), oneSided = true, raise = 0.16f).feed.value

    /** Tree pose as the first side completes: "Switch sides". */
    fun treeSwitch(): CoachFeed = run(treeEx, front().run(0, 31_200, { archetypePoses("tree")[1] }), oneSided = true, raise = 0.16f).feed.value

    /** The end summary of eight squats, two of them shallow. */
    fun squatSummary(): SessionSummary {
        val p = run(squatEx, squatFrames(listOf(0.95, 0.97, 0.6, 0.95, 0.93, 0.55, 0.96, 0.95)))
        var out: SessionSummary? = null
        p.end { out = it }
        return out!!
    }

    /** The end summary of a tree pose held on both legs. */
    fun treeSummary(): SessionSummary {
        val right = archetypePoses("tree")[1]
        val left = right.mirrored()
        val gen = front()
        val frames = gen.run(0, 20_000, { right }) + gen.run(20_000, 2_000, { archetypePoses("stand")[0] }) + gen.run(22_000, 18_000, { left })
        val p = run(treeEx, frames, oneSided = true)
        var out: SessionSummary? = null
        p.end { out = it }
        return out!!
    }

    private val squatEx get() = TestData.repo.exercise("squat")!!
    private val plankEx get() = TestData.repo.exercise("plank")!!
    private val treeEx get() = TestData.repo.exercise("tree_pose")!!
    private val jackEx get() = TestData.repo.exercise("jumping_jack")!!
}
