package app.klabs.kinetry.core.glyph

import app.klabs.kinetry.core.geom.Vec2
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Forward kinematics: joint angles → 14 points.
 *
 * Segment lengths are fractions of figure height (design.md B6). Directions are measured from
 * straight down, + toward the figure's front (side view) or outward (front view).
 */
object GlyphKinematics {
    const val TORSO = 0.30
    const val UPPER_ARM = 0.17
    const val FOREARM = 0.15
    const val THIGH = 0.245
    const val SHIN = 0.235
    const val NECK = 0.05
    const val HEAD_RADIUS = 0.065

    /** Half the shoulder width in front view (side view overlaps both sides). */
    const val SHOULDER_HALF = 0.09

    /** Half the hip width in front view. */
    const val HIP_HALF = 0.055

    private fun dir(deg: Double): Vec2 {
        val r = Math.toRadians(deg)
        return Vec2(sin(r), cos(r))
    }

    /**
     * Computes the figure for [pose] and grounds it: the lowest point (or the bottom of the head
     * circle) sits [GlyphPose.lift] above y = 1, and the figure is centred on x = 0.5.
     */
    fun solve(pose: GlyphPose, view: GlyphView): GlyphFigure {
        val raw = raw(pose, view)
        var maxY = Double.NEGATIVE_INFINITY
        var minX = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        for (p in raw) {
            maxY = maxOf(maxY, p.y); minX = minOf(minX, p.x); maxX = maxOf(maxX, p.x)
        }
        val head = raw[GlyphPoint.HEAD.ordinal]
        maxY = maxOf(maxY, head.y + HEAD_RADIUS)
        minX = minOf(minX, head.x - HEAD_RADIUS)
        maxX = maxOf(maxX, head.x + HEAD_RADIUS)
        val shift = Vec2(0.5 - (minX + maxX) / 2, 1.0 - pose.lift - maxY)
        return GlyphFigure(Array(raw.size) { raw[it] + shift }, view)
    }

    /** Points relative to the pelvis at the origin, before grounding. */
    internal fun raw(pose: GlyphPose, view: GlyphView): Array<Vec2> {
        val front = view == GlyphView.FRONT
        val down = -pose.torso                       // direction neck → pelvis
        val up = 180.0 - pose.torso                  // direction pelvis → neck
        val across = dir(up - 90.0)                  // toward screen-right when upright
        val pelvis = Vec2.ZERO
        val neck = pelvis + dir(up) * TORSO
        val head = neck + dir(up + pose.neck) * (NECK + HEAD_RADIUS)
        // Front view: subject's LEFT appears on screen-right (they face the viewer).
        val sL = 1.0
        val sR = if (front) -1.0 else 1.0
        val shW = if (front) SHOULDER_HALF else 0.0
        val hipW = if (front) HIP_HALF else 0.0

        fun arm(s: Double, shoulder: Double, elbow: Double): Triple<Vec2, Vec2, Vec2> {
            val sh = neck + across * (s * shW)
            val upper = down + s * shoulder
            val el = sh + dir(upper) * UPPER_ARM
            val wr = el + dir(upper + s * elbow) * FOREARM
            return Triple(sh, el, wr)
        }

        fun leg(s: Double, hip: Double, knee: Double): Triple<Vec2, Vec2, Vec2> {
            val h = pelvis + across * (s * hipW)
            val thigh = down + s * hip
            val k = h + dir(thigh) * THIGH
            val a = k + dir(thigh - s * knee) * SHIN
            return Triple(h, k, a)
        }

        val (lSh, lEl, lWr) = arm(sL, pose.lShoulder, pose.lElbow)
        val (rSh, rEl, rWr) = arm(sR, pose.rShoulder, pose.rElbow)
        val (lHip, lKnee, lAnk) = leg(sL, pose.lHip, pose.lKnee)
        val (rHip, rKnee, rAnk) = leg(sR, pose.rHip, pose.rKnee)
        return arrayOf(head, neck, lSh, rSh, lEl, rEl, lWr, rWr, lHip, rHip, lKnee, rKnee, lAnk, rAnk)
    }

    /**
     * Rotates the whole figure (by changing [GlyphPose.torso]) so that [a] and [b] are level,
     * e.g. wrist and ankle in a plank. Every limb angle is relative to the torso, so this is a rigid rotation.
     */
    fun level(pose: GlyphPose, view: GlyphView, a: GlyphPoint, b: GlyphPoint): GlyphPose {
        val raw = raw(pose, view)
        val v = raw[b.ordinal] - raw[a.ordinal]
        if (v.length < 1e-9) return pose
        val alpha = Math.toDegrees(atan2(v.y, v.x))
        // Increasing torso by d rotates the figure clockwise on screen, which adds d to alpha.
        var d = if (kotlin.math.abs(alpha) <= 90.0) -alpha else 180.0 - alpha
        if (d > 180) d -= 360
        if (d < -180) d += 360
        return pose.copy(torso = pose.torso + d)
    }
}
