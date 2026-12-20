package app.klabs.kinetry.core.pose

import app.klabs.kinetry.core.geom.Geometry
import app.klabs.kinetry.core.geom.Vec2
import kotlin.math.abs
import kotlin.math.atan2

/**
 * Straightness of the shoulder–hip–ankle (or –knee) line.
 *
 * @property interior interior angle at the hip, 0–180 (180 = straight).
 * @property signed 180 − deviation when the hip is toward the floor (sag, image +y),
 *   180 + deviation when it is toward the ceiling (pike). So sag < 180 < pike.
 * @property offset perpendicular hip distance from the line divided by the line length; + = toward the floor.
 */
data class BodyLine(val interior: Double, val signed: Double, val offset: Double)

/** Angle helpers on pixel-space points. All results are in degrees. */
object Angles {
    /** Interior angle at [b] (0 = folded, 180 = straight), via `atan2(|cross|, dot)`. NaN for a zero-length ray. */
    fun at(a: Vec2, b: Vec2, c: Vec2): Double = Geometry.interiorAngle(a, b, c)

    /** Interior angle at landmark [b] of [frame], in pixel space. */
    fun at(frame: PoseFrame, a: Int, b: Int, c: Int): Double = at(frame.point(a), frame.point(b), frame.point(c))

    /**
     * Lean of the torso from upright: the angle between hip-mid→shoulder-mid and straight up.
     * 0 = upright, 90 = horizontal, 180 = upside down. NaN if the points coincide.
     */
    fun torsoLean(shoulderMid: Vec2, hipMid: Vec2): Double {
        val v = shoulderMid - hipMid
        if (v.length == 0.0) return Double.NaN
        return Math.toDegrees(atan2(abs(v.x), -v.y))
    }

    /** Torso lean of [frame] using the shoulder and hip midpoints. */
    fun torsoLean(frame: PoseFrame): Double = torsoLean(
        frame.mid(PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER),
        frame.mid(PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP),
    )

    /** Angle (0–90) between the line through [from] and [to] and the vertical, ignoring direction. */
    fun segmentAngleFromVertical(from: Vec2, to: Vec2): Double {
        val v = to - from
        if (v.length == 0.0) return Double.NaN
        return Math.toDegrees(atan2(abs(v.x), abs(v.y)))
    }

    /** Angle (0–90) between the line through [from] and [to] and the horizontal. */
    fun segmentAngleFromHorizontal(from: Vec2, to: Vec2): Double {
        val a = segmentAngleFromVertical(from, to)
        return if (a.isNaN()) a else 90.0 - a
    }

    /**
     * How straight the body line is with the hip as the middle point. Works with the body lying either
     * way round, because the sign comes from image +y (the floor), not from which way the user faces.
     */
    fun bodyLine(shoulder: Vec2, hip: Vec2, end: Vec2): BodyLine {
        val interior = at(shoulder, hip, end)
        val line = end - shoulder
        val len = line.length
        if (len == 0.0 || interior.isNaN()) return BodyLine(Double.NaN, Double.NaN, Double.NaN)
        // Closest point on the line to the hip; compare y (image +y is the floor).
        val t = ((hip - shoulder) dot line) / (len * len)
        val foot = shoulder + line * t
        val dist = (hip - foot).length / len
        val towardFloor = hip.y > foot.y
        val dev = 180.0 - interior
        return BodyLine(
            interior = interior,
            signed = if (towardFloor) 180.0 - dev else 180.0 + dev,
            offset = if (towardFloor) dist else -dist,
        )
    }
}
