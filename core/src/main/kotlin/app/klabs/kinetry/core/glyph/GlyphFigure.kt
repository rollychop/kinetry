package app.klabs.kinetry.core.glyph

import app.klabs.kinetry.core.geom.Geometry
import app.klabs.kinetry.core.geom.Rect
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.geom.Vec2

/** The 14 points of a glyph figure. */
enum class GlyphPoint(val side: Side?) {
    HEAD(null), NECK(null),
    L_SHOULDER(Side.LEFT), R_SHOULDER(Side.RIGHT),
    L_ELBOW(Side.LEFT), R_ELBOW(Side.RIGHT),
    L_WRIST(Side.LEFT), R_WRIST(Side.RIGHT),
    L_HIP(Side.LEFT), R_HIP(Side.RIGHT),
    L_KNEE(Side.LEFT), R_KNEE(Side.RIGHT),
    L_ANKLE(Side.LEFT), R_ANKLE(Side.RIGHT),
}

/** Camera view a glyph is drawn from. Side view faces +x with the LEFT side nearer the viewer. */
enum class GlyphView { SIDE, FRONT }

/** Lines the renderer draws. [side] is null for midline segments. */
enum class Segment(val side: Side?) {
    NECK(null), TORSO(null), SHOULDERS(null), HIPS(null),
    L_UPPER_ARM(Side.LEFT), L_FOREARM(Side.LEFT), R_UPPER_ARM(Side.RIGHT), R_FOREARM(Side.RIGHT),
    L_THIGH(Side.LEFT), L_SHIN(Side.LEFT), R_THIGH(Side.RIGHT), R_SHIN(Side.RIGHT);

    companion object {
        /** Both arms. */
        val ARMS = setOf(L_UPPER_ARM, L_FOREARM, R_UPPER_ARM, R_FOREARM)

        /** Both legs. */
        val LEGS = setOf(L_THIGH, L_SHIN, R_THIGH, R_SHIN)

        /** Both thighs. */
        val THIGHS = setOf(L_THIGH, R_THIGH)
    }
}

/** Joint whose interior angle a glyph annotates. */
enum class GlyphJoint { KNEE, HIP, ELBOW, SHOULDER }

/** The annotated angle of an archetype, e.g. left KNEE for a squat. */
data class KeyAngle(val joint: GlyphJoint, val side: Side = Side.LEFT) {
    /** Points (a, vertex, c) whose interior angle at the vertex is annotated. */
    fun points(): Triple<GlyphPoint, GlyphPoint, GlyphPoint> {
        val l = side == Side.LEFT
        fun p(left: GlyphPoint, right: GlyphPoint) = if (l) left else right
        return when (joint) {
            GlyphJoint.KNEE -> Triple(p(GlyphPoint.L_HIP, GlyphPoint.R_HIP), p(GlyphPoint.L_KNEE, GlyphPoint.R_KNEE), p(GlyphPoint.L_ANKLE, GlyphPoint.R_ANKLE))
            GlyphJoint.HIP -> Triple(p(GlyphPoint.L_SHOULDER, GlyphPoint.R_SHOULDER), p(GlyphPoint.L_HIP, GlyphPoint.R_HIP), p(GlyphPoint.L_KNEE, GlyphPoint.R_KNEE))
            GlyphJoint.ELBOW -> Triple(p(GlyphPoint.L_SHOULDER, GlyphPoint.R_SHOULDER), p(GlyphPoint.L_ELBOW, GlyphPoint.R_ELBOW), p(GlyphPoint.L_WRIST, GlyphPoint.R_WRIST))
            GlyphJoint.SHOULDER -> Triple(p(GlyphPoint.L_HIP, GlyphPoint.R_HIP), p(GlyphPoint.L_SHOULDER, GlyphPoint.R_SHOULDER), p(GlyphPoint.L_ELBOW, GlyphPoint.R_ELBOW))
        }
    }

    /** Monospace label stem, e.g. `KNEE`. The UI appends the degrees (`KNEE 92°`). */
    val label: String get() = joint.name
}

/** A foot drawn from [ankle] to [toe]; [side] says which leg (far-side feet draw at 45%). */
data class Foot(val side: Side, val ankle: Vec2, val toe: Vec2)

/** An annotated angle ready to draw: an arc at [vertex] between the rays to [a] and [c]. */
data class AngleMark(val a: Vec2, val vertex: Vec2, val c: Vec2, val degrees: Double)

/**
 * A posed figure in glyph units (figure height = 1, +y down, ground line at y = 1,
 * horizontally centred on x = 0.5). Use [fit] to map it into a canvas.
 */
class GlyphFigure internal constructor(
    private val pts: Array<Vec2>,
    /** View it was computed for. */
    val view: GlyphView,
) {
    /** Radius of the head circle, centred on [GlyphPoint.HEAD]. */
    val headRadius: Double get() = GlyphKinematics.HEAD_RADIUS

    /** Position of [p]. */
    operator fun get(p: GlyphPoint): Vec2 = pts[p.ordinal]

    /** All 14 points in [GlyphPoint] order. */
    val points: List<Vec2> get() = pts.toList()

    /** Midpoint of the hips (the kinematic root). */
    val pelvis: Vec2 get() = Vec2.mid(this[GlyphPoint.L_HIP], this[GlyphPoint.R_HIP])

    /** Far-side limbs are drawn at 45% opacity in side view. Front view has no far side. */
    fun isNear(side: Side?): Boolean = view == GlyphView.FRONT || side != Side.RIGHT

    /** The two ends of a segment. */
    fun endpoints(s: Segment): Pair<Vec2, Vec2> = when (s) {
        Segment.NECK -> this[GlyphPoint.NECK] to this[GlyphPoint.HEAD]
        Segment.TORSO -> this[GlyphPoint.NECK] to pelvis
        Segment.SHOULDERS -> this[GlyphPoint.L_SHOULDER] to this[GlyphPoint.R_SHOULDER]
        Segment.HIPS -> this[GlyphPoint.L_HIP] to this[GlyphPoint.R_HIP]
        Segment.L_UPPER_ARM -> this[GlyphPoint.L_SHOULDER] to this[GlyphPoint.L_ELBOW]
        Segment.L_FOREARM -> this[GlyphPoint.L_ELBOW] to this[GlyphPoint.L_WRIST]
        Segment.R_UPPER_ARM -> this[GlyphPoint.R_SHOULDER] to this[GlyphPoint.R_ELBOW]
        Segment.R_FOREARM -> this[GlyphPoint.R_ELBOW] to this[GlyphPoint.R_WRIST]
        Segment.L_THIGH -> this[GlyphPoint.L_HIP] to this[GlyphPoint.L_KNEE]
        Segment.L_SHIN -> this[GlyphPoint.L_KNEE] to this[GlyphPoint.L_ANKLE]
        Segment.R_THIGH -> this[GlyphPoint.R_HIP] to this[GlyphPoint.R_KNEE]
        Segment.R_SHIN -> this[GlyphPoint.R_KNEE] to this[GlyphPoint.R_ANKLE]
    }

    /** Segments to draw for this view (side view has no shoulder/hip cross lines). */
    val segments: List<Segment>
        get() = Segment.entries.filter { view == GlyphView.FRONT || (it != Segment.SHOULDERS && it != Segment.HIPS) }

    /** The interior angle for [key], for the annotation arc and label. */
    fun angle(key: KeyAngle): AngleMark {
        val (a, v, c) = key.points()
        return AngleMark(this[a], this[v], this[c], Geometry.interiorAngle(this[a], this[v], this[c]))
    }

    /**
     * Feet, a drawing aid (not part of the 14-point model). Side view: the foot sits at a right angle
     * to the shin, toward the front; if that would go through the floor, the toes touch the floor
     * (heel down or raised), pointing forward, or back along a shin that lies on the floor. Front view: a short outward foot on the
     * floor, or a pointed one in the air.
     */
    val feet: List<Foot> by lazy {
        listOf(Side.LEFT, Side.RIGHT).map { s ->
            val knee = this[if (s == Side.LEFT) GlyphPoint.L_KNEE else GlyphPoint.R_KNEE]
            val ankle = this[if (s == Side.LEFT) GlyphPoint.L_ANKLE else GlyphPoint.R_ANKLE]
            val shin = (ankle - knee).let { it * (1.0 / it.length.coerceAtLeast(1e-9)) }
            val gap = 1.0 - ankle.y
            val toe = if (view == GlyphView.FRONT) {
                if (gap < 0.03) {
                    val out = if (ankle.x >= pelvis.x) 1.0 else -1.0
                    Vec2(ankle.x + out * GlyphKinematics.FOOT_FRONT, ankle.y)
                } else {
                    ankle + shin * minOf(GlyphKinematics.FOOT_FRONT, gap)
                }
            } else {
                val f = GlyphKinematics.FOOT
                val perp = Vec2(shin.y, -shin.x)
                val free = ankle + perp * f
                when {
                    free.y <= 1.0 + 1e-9 -> free
                    else -> {
                        // Heel raised or shin steep: toes point forward. Shin flat on the floor
                        // (kneeling, prone): the foot lies along it.
                        val sx = if (gap > 0.02 || kotlin.math.abs(shin.y) > 0.5) 1.0 else if (shin.x < 0) -1.0 else 1.0
                        val h = gap.coerceIn(0.0, f)
                        Vec2(ankle.x + sx * kotlin.math.sqrt(f * f - h * h), ankle.y + h)
                    }
                }
            }
            Foot(s, ankle, toe)
        }
    }

    /** Bounding box including the head circle, the feet and the ground line (y = 1). */
    val bounds: Rect
        get() {
            val r = headRadius
            val h = this[GlyphPoint.HEAD]
            var box = Rect(h.x - r, h.y - r, h.x + r, h.y + r)
            for (p in pts) box = box.union(Rect(p.x, p.y, p.x, p.y))
            for (ft in feet) box = box.union(Rect(ft.toe.x, ft.toe.y, ft.toe.x, ft.toe.y))
            return box.union(Rect(box.left, 1.0, box.right, 1.0))
        }

    /**
     * Scales and places the figure in a [width] × [height] canvas with [padding] on every side,
     * keeping its aspect ratio, centring it horizontally and putting the ground on the bottom padding line.
     *
     * @param frame the glyph-unit box to fit; pass [GlyphAnimation.bounds] so every keyframe uses
     *   the same scale while animating. Defaults to this figure's own [bounds].
     * @param top padding above the figure when it differs from [padding] (a hero tile needs less room
     *   over the head than at the sides, so the figure can be drawn larger).
     */
    fun fit(width: Double, height: Double, padding: Double, frame: Rect = bounds, top: Double = padding): FittedFigure {
        val w = (width - 2 * padding).coerceAtLeast(1e-6)
        val h = (height - padding - top).coerceAtLeast(1e-6)
        val scale = minOf(w / frame.width.coerceAtLeast(1e-6), h / frame.height.coerceAtLeast(1e-6))
        val ox = padding + (w - frame.width * scale) / 2 - frame.left * scale
        val oy = height - padding - frame.bottom * scale
        fun map(p: Vec2) = Vec2(ox + p.x * scale, oy + p.y * scale)
        return FittedFigure(this, pts.map(::map), headRadius * scale, oy + 1.0 * scale, scale)
    }
}

/**
 * A figure mapped to canvas pixels by [GlyphFigure.fit].
 * @property points canvas positions in [GlyphPoint] order.
 * @property groundY canvas y of the ground line.
 */
class FittedFigure internal constructor(
    val figure: GlyphFigure,
    val points: List<Vec2>,
    val headRadius: Double,
    val groundY: Double,
    val scale: Double,
) {
    /** Canvas position of [p]. */
    operator fun get(p: GlyphPoint): Vec2 = points[p.ordinal]

    /** Canvas endpoints of a segment. */
    fun endpoints(s: Segment): Pair<Vec2, Vec2> {
        val (a, b) = figure.endpoints(s)
        return map(a) to map(b)
    }

    /** Canvas annotation for [key]. */
    fun angle(key: KeyAngle): AngleMark {
        val m = figure.angle(key)
        return AngleMark(map(m.a), map(m.vertex), map(m.c), m.degrees)
    }

    /** Feet in canvas positions. */
    val feet: List<Foot> get() = figure.feet.map { Foot(it.side, map(it.ankle), map(it.toe)) }

    /** Maps a glyph-unit point (e.g. from a prop shape) to the canvas. */
    fun map(p: Vec2): Vec2 {
        val o = points[0]
        val h = figure[GlyphPoint.HEAD]
        return Vec2(o.x + (p.x - h.x) * scale, o.y + (p.y - h.y) * scale)
    }
}
