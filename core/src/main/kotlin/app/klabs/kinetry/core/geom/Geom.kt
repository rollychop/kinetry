package app.klabs.kinetry.core.geom

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** Anatomical side of the body. */
enum class Side {
    LEFT, RIGHT;

    /** The other side. */
    val other: Side get() = if (this == LEFT) RIGHT else LEFT
}

/** A 2D point or vector. In image and glyph coordinates +y points down. */
data class Vec2(val x: Double, val y: Double) {
    operator fun plus(o: Vec2) = Vec2(x + o.x, y + o.y)
    operator fun minus(o: Vec2) = Vec2(x - o.x, y - o.y)
    operator fun times(k: Double) = Vec2(x * k, y * k)

    /** Length of the vector. */
    val length: Double get() = hypot(x, y)

    /** Dot product. */
    infix fun dot(o: Vec2) = x * o.x + y * o.y

    /** z of the 3D cross product (signed area). */
    infix fun cross(o: Vec2) = x * o.y - y * o.x

    companion object {
        val ZERO = Vec2(0.0, 0.0)

        /** Midpoint of [a] and [b]. */
        fun mid(a: Vec2, b: Vec2) = Vec2((a.x + b.x) / 2, (a.y + b.y) / 2)
    }
}

/** Axis-aligned rectangle. */
data class Rect(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width: Double get() = right - left
    val height: Double get() = bottom - top

    /** Smallest rectangle containing both. */
    fun union(o: Rect) = Rect(minOf(left, o.left), minOf(top, o.top), maxOf(right, o.right), maxOf(bottom, o.bottom))
}

/** Plane geometry helpers shared by glyphs and pose math. */
object Geometry {
    /**
     * Interior angle at [b] between rays b→a and b→c, in degrees 0–180 (0 = folded, 180 = straight).
     * Uses `atan2(|cross|, dot)`, which stays accurate near 0° and 180°. Returns NaN if a ray has zero length.
     */
    fun interiorAngle(a: Vec2, b: Vec2, c: Vec2): Double {
        val v1 = a - b
        val v2 = c - b
        if (v1.length == 0.0 || v2.length == 0.0) return Double.NaN
        return Math.toDegrees(atan2(abs(v1 cross v2), v1 dot v2))
    }
}
