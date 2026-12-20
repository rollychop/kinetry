package app.klabs.kinetry.core.testing

import app.klabs.kinetry.core.geom.Vec2
import app.klabs.kinetry.core.glyph.Archetypes
import app.klabs.kinetry.core.glyph.GlyphKinematics
import app.klabs.kinetry.core.glyph.GlyphPoint
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.Landmark
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import kotlin.math.PI
import kotlin.math.cos
import kotlin.random.Random

/**
 * Builds synthetic MediaPipe frames from glyph poses: forward kinematics gives the 14 body points,
 * which are mapped to the 33 BlazePose landmarks in a 1280×720 image, with optional Gaussian jitter,
 * a dimmer far side (side view) and low-visibility dropouts.
 */
class SyntheticPose(
    val view: GlyphView,
    seed: Int = 7,
    /** Standard deviation of the per-landmark jitter, in pixels. */
    var jitterPx: Double = 0.0,
    /** Visibility of the far (right) side in side view. */
    var farVisibility: Float = 0.4f,
    val width: Int = 1280,
    val height: Int = 720,
    /** Figure height in pixels. */
    val scalePx: Double = 560.0,
) {
    private val rng = Random(seed)

    private fun gauss(): Double {
        // Box–Muller.
        val u1 = rng.nextDouble().coerceAtLeast(1e-12)
        val u2 = rng.nextDouble()
        return kotlin.math.sqrt(-2.0 * kotlin.math.ln(u1)) * cos(2 * PI * u2)
    }

    /** One frame at [tMs] for [pose]; [level] rotates the figure so two points are level. */
    fun frame(tMs: Long, pose: GlyphPose, level: Pair<GlyphPoint, GlyphPoint>? = null, visibility: Float = 0.95f): PoseFrame {
        val p = level?.let { GlyphKinematics.level(pose, view, it.first, it.second) } ?: pose
        val fig = GlyphKinematics.solve(p, view)
        fun px(g: Vec2) = Vec2(width / 2.0 + (g.x - 0.5) * scalePx, height - 50.0 + (g.y - 1.0) * scalePx)
        val pts = HashMap<Int, Vec2>()
        val side = view == GlyphView.SIDE
        val head = px(fig[GlyphPoint.HEAD])
        val r = GlyphKinematics.HEAD_RADIUS * scalePx
        val face = if (side) Vec2(r * 0.9, 0.0) else Vec2.ZERO
        pts[PoseLandmark.NOSE] = head + face
        for (i in 1..6) pts[i] = head + face * 0.8 + Vec2(if (i <= 3) r * 0.3 else -r * 0.3, -r * 0.3)
        pts[PoseLandmark.LEFT_EAR] = head + Vec2(if (side) 0.0 else r * 0.8, 0.0)
        pts[PoseLandmark.RIGHT_EAR] = head + Vec2(if (side) 0.0 else -r * 0.8, 0.0)
        pts[PoseLandmark.MOUTH_LEFT] = head + face + Vec2(r * 0.2, r * 0.4)
        pts[PoseLandmark.MOUTH_RIGHT] = head + face + Vec2(-r * 0.2, r * 0.4)
        val map = mapOf(
            PoseLandmark.LEFT_SHOULDER to GlyphPoint.L_SHOULDER, PoseLandmark.RIGHT_SHOULDER to GlyphPoint.R_SHOULDER,
            PoseLandmark.LEFT_ELBOW to GlyphPoint.L_ELBOW, PoseLandmark.RIGHT_ELBOW to GlyphPoint.R_ELBOW,
            PoseLandmark.LEFT_WRIST to GlyphPoint.L_WRIST, PoseLandmark.RIGHT_WRIST to GlyphPoint.R_WRIST,
            PoseLandmark.LEFT_HIP to GlyphPoint.L_HIP, PoseLandmark.RIGHT_HIP to GlyphPoint.R_HIP,
            PoseLandmark.LEFT_KNEE to GlyphPoint.L_KNEE, PoseLandmark.RIGHT_KNEE to GlyphPoint.R_KNEE,
            PoseLandmark.LEFT_ANKLE to GlyphPoint.L_ANKLE, PoseLandmark.RIGHT_ANKLE to GlyphPoint.R_ANKLE,
        )
        map.forEach { (i, g) -> pts[i] = px(fig[g]) }
        for ((hand, wrist) in listOf(17 to 15, 19 to 15, 21 to 15, 18 to 16, 20 to 16, 22 to 16)) pts[hand] = pts.getValue(wrist)
        val heel = if (side) Vec2(-0.03, 0.02) else Vec2(0.0, 0.02)
        val toe = if (side) Vec2(0.07, 0.02) else Vec2(0.0, 0.03)
        pts[PoseLandmark.LEFT_HEEL] = px(fig[GlyphPoint.L_ANKLE] + heel)
        pts[PoseLandmark.RIGHT_HEEL] = px(fig[GlyphPoint.R_ANKLE] + heel)
        pts[PoseLandmark.LEFT_FOOT_INDEX] = px(fig[GlyphPoint.L_ANKLE] + toe)
        pts[PoseLandmark.RIGHT_FOOT_INDEX] = px(fig[GlyphPoint.R_ANKLE] + toe)

        val rightSide = setOf(4, 5, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 26, 28, 30, 32)
        val lms = (0 until PoseLandmark.COUNT).map { i ->
            val p0 = pts.getValue(i)
            val pj = if (jitterPx > 0) p0 + Vec2(gauss() * jitterPx, gauss() * jitterPx) else p0
            val vis = if (side && i in rightSide) minOf(farVisibility, visibility) else visibility
            Landmark((pj.x / width).toFloat(), (pj.y / height).toFloat(), 0f, vis, 0.97f)
        }
        return PoseFrame(tMs, lms, width, height)
    }

    /** A frame with no person. */
    fun empty(tMs: Long) = PoseFrame(tMs, emptyList(), width, height)

    companion object {
        const val FPS = 30
        const val FRAME_MS = 1000L / FPS

        /** Baked keyframe poses of an archetype (level constraints applied). */
        fun archetypePoses(id: String): List<GlyphPose> = Archetypes.byId(id)!!.animation().poses

        /**
         * Cosine 0 → 1 → 0 profile over [periodMs], repeated: depth of the movement at [tMs].
         */
        fun cycle(tMs: Long, periodMs: Long): Double = (1 - cos(2 * PI * (tMs % periodMs) / periodMs)) / 2
    }
}

/** Generates a sequence of frames at 30 fps from [startMs] for [durationMs]. */
fun SyntheticPose.run(startMs: Long, durationMs: Long, pose: (Long) -> GlyphPose?, level: Pair<GlyphPoint, GlyphPoint>? = null, visibility: (Long) -> Float = { 0.95f }): List<PoseFrame> {
    val out = mutableListOf<PoseFrame>()
    var t = startMs
    while (t < startMs + durationMs) {
        val p = pose(t)
        out += if (p == null) empty(t) else frame(t, p, level, visibility(t))
        t += SyntheticPose.FRAME_MS
    }
    return out
}
