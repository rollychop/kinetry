package app.klabs.kinetry.core.glyph

import app.klabs.kinetry.core.geom.Rect
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor

/**
 * One keyframe of an archetype.
 * @property level if set, the figure is rotated so these two points are level (e.g. hands and feet on the floor).
 */
data class GlyphKeyframe(val pose: GlyphPose, val level: Pair<GlyphPoint, GlyphPoint>? = null)

/**
 * A reusable movement drawing: 2–4 keyframes, the view, the annotated angle and the working segments.
 *
 * @property standing true when the feet carry the weight; tests check an ankle touches the ground.
 * @property working segments drawn in the discipline colour (prime movers).
 */
data class GlyphArchetype(
    val id: String,
    val view: GlyphView,
    val keyframes: List<GlyphKeyframe>,
    val keyAngle: KeyAngle,
    val working: Set<Segment>,
    val standing: Boolean = false,
) {
    init {
        require(keyframes.size in 2..4) { "$id needs 2–4 keyframes" }
    }

    /** Animation for this archetype with no overrides. */
    fun animation(): GlyphAnimation = GlyphAnimation(this, keyframes)
}

/**
 * An archetype with an exercise's overrides applied and floor contacts solved, ready to animate.
 * Build one with [Archetypes.forRef] (or [GlyphArchetype.animation]).
 */
class GlyphAnimation internal constructor(
    val archetype: GlyphArchetype,
    frames: List<GlyphKeyframe>,
) {
    /** Keyframe poses with [GlyphKeyframe.level] already applied. */
    val poses: List<GlyphPose> = frames.map { k ->
        k.level?.let { (a, b) -> GlyphKinematics.level(k.pose, archetype.view, a, b) } ?: k.pose
    }

    /** Figure for keyframe [i]. */
    fun keyframe(i: Int): GlyphFigure = GlyphKinematics.solve(poses[i], archetype.view)

    /**
     * Pose at loop [phase] (wraps to 0..1). The loop visits every keyframe and returns to the
     * first (2 frames: 0→1→0). Each leg is eased with a sine ease-in-out so the figure pauses at
     * keyframes; pass `ease = false` for linear timing.
     */
    fun poseAt(phase: Double, ease: Boolean = true): GlyphPose {
        val n = poses.size
        val p = phase - floor(phase)
        val x = p * n
        val i = x.toInt().coerceAtMost(n - 1)
        val local = x - i
        val t = if (ease) (1 - cos(PI * local)) / 2 else local
        return GlyphPose.lerp(poses[i], poses[(i + 1) % n], t)
    }

    /** Figure at loop [phase]. */
    fun figureAt(phase: Double, ease: Boolean = true): GlyphFigure =
        GlyphKinematics.solve(poseAt(phase, ease), archetype.view)

    /** Box (glyph units) holding the figure at every phase; use it as `frame` in [GlyphFigure.fit]. */
    val bounds: Rect by lazy {
        (0 until SAMPLES).map { figureAt(it.toDouble() / SAMPLES).bounds }.reduce(Rect::union)
    }

    private companion object {
        const val SAMPLES = 48
    }
}
