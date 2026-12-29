package app.klabs.kinetry.core.human3d

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Allocation-free 3D maths for the 3D human (the same conventions as tools/human3d/rigmath.py).
 *
 * Matrices are 3x3 rotations stored row-major in a DoubleArray at an offset (9 values); vectors are 3 values at an
 * offset. Every function writes into the array it is given, so the per-frame path allocates nothing. Outputs must
 * not alias inputs unless a function says so.
 */
internal object H3 {
    const val DEG = Math.PI / 180.0

    fun identity(m: DoubleArray, o: Int = 0) {
        for (i in 0 until 9) m[o + i] = 0.0
        m[o] = 1.0; m[o + 4] = 1.0; m[o + 8] = 1.0
    }

    fun copy9(src: DoubleArray, so: Int, dst: DoubleArray, d: Int) = System.arraycopy(src, so, dst, d, 9)

    /** out = a * b. */
    fun mul(a: DoubleArray, ao: Int, b: DoubleArray, bo: Int, out: DoubleArray, oo: Int) {
        for (r in 0 until 3) for (c in 0 until 3) {
            out[oo + 3 * r + c] = a[ao + 3 * r] * b[bo + c] + a[ao + 3 * r + 1] * b[bo + 3 + c] + a[ao + 3 * r + 2] * b[bo + 6 + c]
        }
    }

    /** out = a^T * b. */
    fun mulTA(a: DoubleArray, ao: Int, b: DoubleArray, bo: Int, out: DoubleArray, oo: Int) {
        for (r in 0 until 3) for (c in 0 until 3) {
            out[oo + 3 * r + c] = a[ao + r] * b[bo + c] + a[ao + 3 + r] * b[bo + 3 + c] + a[ao + 6 + r] * b[bo + 6 + c]
        }
    }

    /** out = a * b^T. */
    fun mulBT(a: DoubleArray, ao: Int, b: DoubleArray, bo: Int, out: DoubleArray, oo: Int) {
        for (r in 0 until 3) for (c in 0 until 3) {
            out[oo + 3 * r + c] = a[ao + 3 * r] * b[bo + 3 * c] + a[ao + 3 * r + 1] * b[bo + 3 * c + 1] + a[ao + 3 * r + 2] * b[bo + 3 * c + 2]
        }
    }

    /** out = m * v (v may alias out). */
    fun apply(m: DoubleArray, mo: Int, v: DoubleArray, vo: Int, out: DoubleArray, oo: Int) {
        val x = v[vo]; val y = v[vo + 1]; val z = v[vo + 2]
        out[oo] = m[mo] * x + m[mo + 1] * y + m[mo + 2] * z
        out[oo + 1] = m[mo + 3] * x + m[mo + 4] * y + m[mo + 5] * z
        out[oo + 2] = m[mo + 6] * x + m[mo + 7] * y + m[mo + 8] * z
    }

    /** Rotation about [ax, ay, az] (normalised here) by [angle]; identity for a zero axis or angle (rigmath.rodrigues). */
    fun rodrigues(ax: Double, ay: Double, az: Double, angle: Double, out: DoubleArray, o: Int) {
        val n = sqrt(ax * ax + ay * ay + az * az)
        if (n < 1e-12 || abs(angle) < 1e-12) { identity(out, o); return }
        val x = ax / n; val y = ay / n; val z = az / n
        val s = sin(angle); val c = 1.0 - cos(angle)
        // I + s K + c K^2
        out[o] = 1.0 + c * (-(y * y + z * z)); out[o + 1] = -s * z + c * x * y; out[o + 2] = s * y + c * x * z
        out[o + 3] = s * z + c * x * y; out[o + 4] = 1.0 + c * (-(x * x + z * z)); out[o + 5] = -s * x + c * y * z
        out[o + 6] = -s * y + c * x * z; out[o + 7] = s * x + c * y * z; out[o + 8] = 1.0 + c * (-(x * x + y * y))
    }

    /** Axis-angle vector of a rotation into out[oo..oo+2] (rigmath.rotvec, including its near-180 branch). */
    fun rotvec(m: DoubleArray, mo: Int, out: DoubleArray, oo: Int) {
        val tr = m[mo] + m[mo + 4] + m[mo + 8]
        val c = ((tr - 1) / 2).coerceIn(-1.0, 1.0)
        val ang = acos(c)
        if (ang < 1e-9) { out[oo] = 0.0; out[oo + 1] = 0.0; out[oo + 2] = 0.0; return }
        if (Math.PI - ang < 1e-6) {
            // A = (R + I) / 2: the column of its largest diagonal entry
            val d0 = (m[mo] + 1) / 2; val d1 = (m[mo + 4] + 1) / 2; val d2 = (m[mo + 8] + 1) / 2
            val i = if (d0 >= d1 && d0 >= d2) 0 else if (d1 >= d2) 1 else 2
            val aii = max(if (i == 0) d0 else if (i == 1) d1 else d2, 1e-12)
            val sq = sqrt(aii)
            for (r in 0 until 3) {
                val a = if (r == i) (m[mo + 4 * i] + 1) / 2 else m[mo + 3 * r + i] / 2
                out[oo + r] = a / sq * ang
            }
            return
        }
        val k = 2 * sin(ang)
        out[oo] = (m[mo + 7] - m[mo + 5]) / k * ang
        out[oo + 1] = (m[mo + 2] - m[mo + 6]) / k * ang
        out[oo + 2] = (m[mo + 3] - m[mo + 1]) / k * ang
    }

    /** out = r0 * rodrigues(rotvec(r0^T r1), half its angle): the half-way rotation (correctives._slerp_half). */
    fun slerpHalf(r0: DoubleArray, o0: Int, r1: DoubleArray, o1: Int, out: DoubleArray, oo: Int, scratch: DoubleArray) {
        // scratch: 21 values
        mulTA(r0, o0, r1, o1, scratch, 0)
        rotvec(scratch, 0, scratch, 9)
        val x = scratch[9]; val y = scratch[10]; val z = scratch[11]
        rodrigues(x, y, z, 0.5 * sqrt(x * x + y * y + z * z), scratch, 12)
        mul(r0, o0, scratch, 12, out, oo)
    }

    /**
     * Twist angle (radians, in -pi..pi) of rotation m about the unit axis (a): the swing-twist split with the
     * quaternion's w >= 0 (rotvec's angle is in 0..pi). Matches GNM's deformation rig on the human3d-v1 fixtures.
     */
    fun twistAngle(m: DoubleArray, mo: Int, ax: Double, ay: Double, az: Double, scratch: DoubleArray): Double {
        rotvec(m, mo, scratch, 0)
        val x = scratch[0]; val y = scratch[1]; val z = scratch[2]
        val ang = sqrt(x * x + y * y + z * z)
        if (ang < 1e-12) return 0.0
        val s = sin(ang / 2) / ang
        val w = cos(ang / 2)
        val p = (x * ax + y * ay + z * az) * s
        // projected quaternion (w, p * axis), normalised: its angle about the axis
        return 2 * atan2(p, w)
    }

    /** Smallest rotation taking direction u onto v (rigmath.swing). */
    fun swing(ux: Double, uy: Double, uz: Double, vx: Double, vy: Double, vz: Double, out: DoubleArray, o: Int) {
        val nu = sqrt(ux * ux + uy * uy + uz * uz); val nv = sqrt(vx * vx + vy * vy + vz * vz)
        val ax = ux / nu; val ay = uy / nu; val az = uz / nu
        val bx = vx / nv; val by = vy / nv; val bz = vz / nv
        val c = (ax * bx + ay * by + az * bz).coerceIn(-1.0, 1.0)
        val cx = ay * bz - az * by; val cy = az * bx - ax * bz; val cz = ax * by - ay * bx
        if (sqrt(cx * cx + cy * cy + cz * cz) < 1e-9) {
            if (c > 0) { identity(out, o); return }
            val px: Double; val py: Double
            if (abs(ax) < 0.9) { px = 1.0; py = 0.0 } else { px = 0.0; py = 1.0 }
            // axis = u x p
            rodrigues(ay * 0 - az * py, az * px - ax * 0, ax * py - ay * px, Math.PI, out, o)
            return
        }
        rodrigues(cx, cy, cz, acos(c), out, o)
    }

    /**
     * Rotation mapping the rest frame (a0 axis, b0 reference) onto the posed frame (a1, b1): each pair is
     * orthonormalised (b made perpendicular to a), then out = F1 * F0^T. scratch: 18 values.
     */
    fun alignFrames(
        a0x: Double, a0y: Double, a0z: Double, b0x: Double, b0y: Double, b0z: Double,
        a1x: Double, a1y: Double, a1z: Double, b1x: Double, b1y: Double, b1z: Double,
        out: DoubleArray, o: Int, scratch: DoubleArray,
    ) {
        frameOf(a0x, a0y, a0z, b0x, b0y, b0z, scratch, 0)
        frameOf(a1x, a1y, a1z, b1x, b1y, b1z, scratch, 9)
        // columns of F are (a, b, a x b): stored as rows here, so out = F1^T(rows) ... = R1rows^T * R0rows
        mulTA(scratch, 9, scratch, 0, out, o)
    }

    /** Rows: unit a, unit (b - (b.a) a), their cross. */
    private fun frameOf(ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double, out: DoubleArray, o: Int) {
        val na = sqrt(ax * ax + ay * ay + az * az)
        val x = ax / na; val y = ay / na; val z = az / na
        val d = bx * x + by * y + bz * z
        var px = bx - d * x; var py = by - d * y; var pz = bz - d * z
        val np = sqrt(px * px + py * py + pz * pz)
        px /= np; py /= np; pz /= np
        out[o] = x; out[o + 1] = y; out[o + 2] = z
        out[o + 3] = px; out[o + 4] = py; out[o + 5] = pz
        out[o + 6] = y * pz - z * py; out[o + 7] = z * px - x * pz; out[o + 8] = x * py - y * px
    }

    /** Rotation angle (radians) of a^T b, for rotation-matrix distances. */
    fun angleBetween(a: DoubleArray, ao: Int, b: DoubleArray, bo: Int): Double {
        var tr = 0.0
        for (i in 0 until 3) tr += a[ao + 3 * 0 + i] * b[bo + i] + a[ao + 3 + i] * b[bo + 3 + i] + a[ao + 6 + i] * b[bo + 6 + i]
        return acos(((tr - 1) / 2).coerceIn(-1.0, 1.0))
    }

    /** smoothstep of x from a to b (correctives._smooth). */
    fun smooth(x: Double, a: Double, b: Double): Double {
        val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    /** correctives._soft_floor. */
    fun softFloor(s: Double, soft: Double, margin: Double): Double {
        if (s >= soft) return s
        val a = soft - margin
        return margin + a * exp(minOf(s - soft, 0.0) / a)
    }
}
