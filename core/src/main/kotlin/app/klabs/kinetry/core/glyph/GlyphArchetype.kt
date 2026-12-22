package app.klabs.kinetry.core.glyph

import app.klabs.kinetry.core.geom.Rect
import app.klabs.kinetry.core.geom.Vec2
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor

/**
 * A contact: limb end [end] (ankle or wrist) is bent to reach [to] (another point of the same
 * figure) plus [offset], in glyph units (+y down). Used for a foot on the standing leg (tree),
 * a hand on an ankle (quad stretch) or a rear foot on the floor.
 */
data class GlyphPin(val end: GlyphPoint, val to: GlyphPoint, val offset: Vec2 = Vec2.ZERO)

/**
 * One keyframe of an archetype.
 * @property level if set, the figure is rotated so these two points are level (e.g. hands and feet on the floor).
 * @property tilt extra rotation (degrees, + clockwise on screen) after levelling, e.g. hands on a bench.
 * @property pins contacts solved after levelling, in order.
 */
data class GlyphKeyframe(
    val pose: GlyphPose,
    val level: Pair<GlyphPoint, GlyphPoint>? = null,
    val tilt: Double = 0.0,
    val pins: List<GlyphPin> = emptyList(),
)

/**
 * A reusable movement drawing: 2–4 keyframes, the view, the annotated angle and the working segments.
 *
 * @property standing true when the feet carry the weight; tests check an ankle touches the ground.
 * @property working segments drawn in the discipline colour (prime movers).
 * @property props equipment drawn with the figure.
 * @property anchor point kept still while animating (a planted foot); null centres each frame.
 */
data class GlyphArchetype(
    val id: String,
    val view: GlyphView,
    val keyframes: List<GlyphKeyframe>,
    val keyAngle: KeyAngle,
    val working: Set<Segment>,
    val standing: Boolean = false,
    val props: List<GlyphProp> = emptyList(),
    val anchor: GlyphPoint? = null,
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
    /** Keyframe poses with [GlyphKeyframe.level], [GlyphKeyframe.tilt] and [GlyphKeyframe.pins] applied. */
    val poses: List<GlyphPose> = frames.map { k ->
        val view = archetype.view
        var pose = k.level?.let { (a, b) -> GlyphKinematics.level(k.pose, view, a, b, k.tilt) }
            ?: if (k.tilt != 0.0) k.pose.copy(torso = k.pose.torso + k.tilt) else k.pose
        for (pin in k.pins) {
            val raw = GlyphKinematics.raw(GlyphKinematics.clearHeadIfSide(pose, view, display = true), view, display = true)
            pose = GlyphKinematics.reach(pose, view, pin.end, raw[pin.to.ordinal] + pin.offset, display = true)
        }
        pose
    }

    /** Figure for keyframe [i]. */
    fun keyframe(i: Int): GlyphFigure = GlyphKinematics.solve(poses[i], archetype.view, archetype.anchor, display = true)

    /** Props for [figure] (a frame of this animation), in glyph units. */
    fun props(figure: GlyphFigure): List<PropShape> {
        if (archetype.props.isEmpty()) return emptyList()
        val ref = keyframe(0)
        return archetype.props.flatMap { it.shapes(figure, ref) }
    }

    /** True for floor moves without furniture: the renderer draws a mat under the figure. */
    val mat: Boolean get() = !archetype.standing && archetype.props.none { it.fixed } && archetype.view == GlyphView.SIDE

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
        GlyphKinematics.solve(poseAt(phase, ease), archetype.view, archetype.anchor, display = true)

    /** Box (glyph units) holding the figure and its props at every phase; use it as `frame` in [GlyphFigure.fit]. */
    val bounds: Rect by lazy {
        (0 until SAMPLES).map { i ->
            val f = figureAt(i.toDouble() / SAMPLES)
            props(f).fold(f.bounds) { acc, s -> acc.union(s.box) }
        }.reduce(Rect::union)
    }

    private companion object {
        const val SAMPLES = 48
    }
}
