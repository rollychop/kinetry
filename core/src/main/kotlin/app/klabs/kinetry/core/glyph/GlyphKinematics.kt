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

    /**
     * Side view: the shoulder joint sits this far below the neck base, so raised arms start clearly
     * below the head circle instead of seeming to grow out of it (critique M1 A, M2 10).
     */
    const val SHOULDER_DROP = 0.06

    /** Side view: arm lines keep at least this gap (figure heights) from the head circle. */
    const val HEAD_CLEARANCE = 0.055

    /** The gap for drawn figures, whose raised arms already pass beside the face ([OVERHEAD_ROOT]). */
    const val DISPLAY_HEAD_CLEARANCE = 0.03

    /**
     * Side view: a raised arm's elbow is placed from a root this far toward the side it points to
     * (forward for arms overhead), so the upper arm runs from the shoulder up beside the face instead
     * of through the head circle, the way a raised arm sits beside the ear in profile (critique M1 A:
     * "offset the overhead-arm root ±0.06h"). The shoulder point itself stays on the torso.
     */
    const val OVERHEAD_ROOT = 0.07

    /** Side view: the head tilts at most this far (degrees) to clear the arms. */
    const val MAX_HEAD_TILT = 60.0

    /** Side-view foot length (drawn from the ankle; see [GlyphFigure.feet]). */
    const val FOOT = 0.08

    /** Front-view foot length. */
    const val FOOT_FRONT = 0.045

    private fun dir(deg: Double): Vec2 {
        val r = Math.toRadians(deg)
        return Vec2(sin(r), cos(r))
    }

    /** Direction in degrees (0 = down, 90 = +x, 180 = up) of the vector [v]. */
    internal fun degreesOf(v: Vec2): Double = Math.toDegrees(atan2(v.x, v.y))

    /**
     * Computes the figure for [pose] and grounds it: the lowest point (or the bottom of the head
     * circle) sits [GlyphPose.lift] above y = 1. The figure is centred on x = 0.5, or, with
     * [anchor], that point sits on x = 0.5 (so a planted foot doesn't slide while animating).
     * In side view the head tilts just enough that no arm line crosses it.
     *
     * [display] is for drawn glyphs: a raised arm of an upright figure passes beside the face (see
     * [OVERHEAD_ROOT]) instead of the head tilting back. The camera coach's synthetic test frames use
     * the plain anatomy (false).
     */
    fun solve(pose: GlyphPose, view: GlyphView, anchor: GlyphPoint? = null, display: Boolean = false): GlyphFigure {
        val raw = raw(if (view == GlyphView.SIDE) clearHead(pose, display) else pose, view, display)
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
        val x = anchor?.let { raw[it.ordinal].x } ?: ((minX + maxX) / 2)
        val shift = Vec2(0.5 - x, 1.0 - pose.lift - maxY)
        return GlyphFigure(Array(raw.size) { raw[it] + shift }, view)
    }

    /**
     * Smallest gap between the head circle and any arm segment. An arm whose hand is at the head
     * (hands behind the head, a hand pulling the head) is meant to touch it and is skipped.
     */
    internal fun headGap(raw: Array<Vec2>): Double {
        val h = raw[GlyphPoint.HEAD.ordinal]
        fun seg(a: GlyphPoint, b: GlyphPoint) = distToSegment(h, raw[a.ordinal], raw[b.ordinal])
        fun arm(sh: GlyphPoint, el: GlyphPoint, wr: GlyphPoint): Double =
            if ((raw[wr.ordinal] - h).length < HEAD_RADIUS + 0.06) Double.POSITIVE_INFINITY else minOf(seg(sh, el), seg(el, wr))
        return minOf(
            arm(GlyphPoint.L_SHOULDER, GlyphPoint.L_ELBOW, GlyphPoint.L_WRIST),
            arm(GlyphPoint.R_SHOULDER, GlyphPoint.R_ELBOW, GlyphPoint.R_WRIST),
        ) - HEAD_RADIUS
    }

    internal fun distToSegment(p: Vec2, a: Vec2, b: Vec2): Double {
        val ab = b - a
        val len2 = ab dot ab
        if (len2 < 1e-12) return (p - a).length
        val t = (((p - a) dot ab) / len2).coerceIn(0.0, 1.0)
        return (p - (a + ab * t)).length
    }

    /**
     * Side view: if an arm still passes through the head, tilts the head forward or back in 3° steps,
     * up to [MAX_HEAD_TILT], until the arms clear it. Picks the smaller tilt; ties go to the
     * direction with more room. Raised arms clear the head mostly by [overheadShift], so the head
     * stays nearly upright (a head thrown back read as a strain, UI recheck minor 5).
     */
    internal fun clearHead(pose: GlyphPose, display: Boolean = false): GlyphPose {
        val need = if (display) DISPLAY_HEAD_CLEARANCE else HEAD_CLEARANCE
        val g0 = headGap(raw(pose, GlyphView.SIDE, display))
        if (g0 >= need) return pose
        // If no tilt reaches the full clearance, the one with the widest gap wins.
        var best = pose
        var bestGap = g0
        var d = 3.0
        while (d <= MAX_HEAD_TILT) {
            val back = pose.copy(neck = pose.neck - d)
            val fwd = pose.copy(neck = pose.neck + d)
            val gb = headGap(raw(back, GlyphView.SIDE, display))
            val gf = headGap(raw(fwd, GlyphView.SIDE, display))
            if (gb >= need || gf >= need) return if (gb >= gf) back else fwd
            if (gb > bestGap + 1e-9) { best = back; bestGap = gb }
            if (gf > bestGap + 1e-9) { best = fwd; bestGap = gf }
            d += 3.0
        }
        return best
    }

    internal fun clearHeadIfSide(pose: GlyphPose, view: GlyphView, display: Boolean = false) =
        if (view == GlyphView.SIDE) clearHead(pose, display) else pose

    /**
     * Side view: how far (figure heights, + toward the figure's front) a raised arm's root moves, so
     * an arm overhead clears the head without tilting it. Ramps in from 120° to 160° of shoulder
     * flexion either way and is full beyond; an arm reaching back over the head moves back.
     */
    internal fun overheadShift(shoulder: Double): Double {
        var a = shoulder % 360.0
        if (a > 180) a -= 360
        if (a <= -180) a += 360
        val t = ((kotlin.math.abs(a) - 120.0) / 40.0).coerceIn(0.0, 1.0)
        return OVERHEAD_ROOT * t * (if (a >= 0) 1.0 else -1.0)
    }

    /**
     * 1 for a trunk within 40° of upright, fading to 0 at 70°: lying or folded figures keep their
     * arms on the line of the body (overhead on the floor, between the arms in a down dog), where the
     * head may cover them.
     */
    internal fun uprightWeight(torso: Double): Double = ((70.0 - kotlin.math.abs(torso)) / 30.0).coerceIn(0.0, 1.0)

    /** Points relative to the pelvis at the origin, before grounding. */
    internal fun raw(pose: GlyphPose, view: GlyphView, display: Boolean = false): Array<Vec2> {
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

        val shoulderBase = if (front) neck else neck + dir(down) * SHOULDER_DROP

        fun arm(s: Double, shoulder: Double, elbow: Double): Triple<Vec2, Vec2, Vec2> {
            val sh = shoulderBase + across * (s * shW)
            val upper = down + s * shoulder
            // A raised arm's elbow is placed from a root moved toward its side, so the upper arm runs
            // from the shoulder up beside the face; the shoulder itself stays on the torso.
            val shift = if (front || !display) 0.0 else overheadShift(shoulder) * uprightWeight(pose.torso)
            val el = if (shift == 0.0) sh + dir(upper) * UPPER_ARM else {
                // Aim at the shifted root's elbow, keeping the upper arm's length.
                val v = sh + across * shift + dir(upper) * UPPER_ARM - sh
                sh + v * (UPPER_ARM / v.length)
            }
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
    fun level(pose: GlyphPose, view: GlyphView, a: GlyphPoint, b: GlyphPoint, tilt: Double = 0.0): GlyphPose {
        val raw = raw(pose, view)
        val v = raw[b.ordinal] - raw[a.ordinal]
        if (v.length < 1e-9) return pose
        val alpha = Math.toDegrees(atan2(v.y, v.x))
        // Increasing torso by d rotates the figure clockwise on screen, which adds d to alpha.
        var d = if (kotlin.math.abs(alpha) <= 90.0) -alpha else 180.0 - alpha
        if (d > 180) d -= 360
        if (d < -180) d += 360
        return pose.copy(torso = pose.torso + d + tilt)
    }

    /**
     * Two-bone IK: bends the limb that ends at [end] (an ankle or wrist) so the end reaches [target]
     * (pelvis-relative, unrotated raw coordinates). Of the two solutions, keeps the one whose middle
     * joint is nearer where it was. Only that limb's two angles change.
     */
    fun reach(pose: GlyphPose, view: GlyphView, end: GlyphPoint, target: Vec2, display: Boolean = false): GlyphPose {
        val leg = end == GlyphPoint.L_ANKLE || end == GlyphPoint.R_ANKLE
        val left = end.side == app.klabs.kinetry.core.geom.Side.LEFT
        require(leg || end == GlyphPoint.L_WRIST || end == GlyphPoint.R_WRIST) { "reach needs an ankle or wrist" }
        val raw = raw(if (view == GlyphView.SIDE) clearHead(pose, display) else pose, view, display)
        val (baseP, midP) = when {
            leg && left -> GlyphPoint.L_HIP to GlyphPoint.L_KNEE
            leg -> GlyphPoint.R_HIP to GlyphPoint.R_KNEE
            left -> GlyphPoint.L_SHOULDER to GlyphPoint.L_ELBOW
            else -> GlyphPoint.R_SHOULDER to GlyphPoint.R_ELBOW
        }
        val a = if (leg) THIGH else UPPER_ARM
        val b = if (leg) SHIN else FOREARM
        val base = raw[baseP.ordinal]
        val oldMid = raw[midP.ordinal]
        val v = target - base
        val d = v.length.coerceIn(kotlin.math.abs(a - b) + 1e-6, a + b - 1e-6)
        val u = if (v.length < 1e-9) Vec2(0.0, 1.0) else v * (1.0 / v.length)
        val cosA = ((a * a + d * d - b * b) / (2 * a * d)).coerceIn(-1.0, 1.0)
        val ang = kotlin.math.acos(cosA)
        fun rot(w: Vec2, t: Double) = Vec2(w.x * cos(t) - w.y * sin(t), w.x * sin(t) + w.y * cos(t))
        val end1 = base + u * d
        val mids = listOf(base + rot(u, ang) * a, base + rot(u, -ang) * a)
        val mid = mids.minBy { (it - oldMid).length }
        val upperDeg = degreesOf(mid - base)
        val lowerDeg = degreesOf(end1 - mid)
        val down = -pose.torso
        val sign = if (view == GlyphView.FRONT && !left) -1.0 else 1.0
        // upper = down + s * first, lower = upper + s * second (arms) or upper - s * second (legs).
        val first = unwrap((upperDeg - down) * sign, if (leg) (if (left) pose.lHip else pose.rHip) else (if (left) pose.lShoulder else pose.rShoulder))
        val secondRaw = if (leg) (upperDeg - lowerDeg) * sign else (lowerDeg - upperDeg) * sign
        val second = unwrap(secondRaw, if (leg) (if (left) pose.lKnee else pose.rKnee) else (if (left) pose.lElbow else pose.rElbow))
        return when {
            leg && left -> pose.copy(lHip = first, lKnee = second)
            leg -> pose.copy(rHip = first, rKnee = second)
            left -> pose.copy(lShoulder = first, lElbow = second)
            else -> pose.copy(rShoulder = first, rElbow = second)
        }
    }

    /** [deg] shifted by whole turns to lie within 180° of [near], so animations don't spin. */
    private fun unwrap(deg: Double, near: Double): Double {
        var x = deg
        while (x - near > 180) x -= 360
        while (x - near < -180) x += 360
        return x
    }
}
