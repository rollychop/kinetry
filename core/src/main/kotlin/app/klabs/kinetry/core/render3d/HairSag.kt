package app.klabs.kinetry.core.render3d

import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The ponytail's gravity bend (M3, UI critique 10): the hair cards are rigid on the head bone, so a prone body (push-up,
 * plank) held the ponytail out straight behind the head. The cards behind the skull turn about a root at the back
 * of the head toward where gravity now pulls in the head's own (bind) frame, by [STIFF] of the head's tilt from
 * upright and more the further they are from the root ([weight]): standing, nothing moves; prone, the tail hangs.
 * The hair vertex shader does the same per vertex (Shaders.HAIR_VS); this is its CPU twin for tests and picks.
 */
object HairSag {
    /** Share of the head's tilt the tail follows (a ponytail is no rope). */
    const val STIFF = 0.75f
    /** The root sits this far behind the head's centre (m); cards this far behind the root bend fully. */
    const val ROOT_BACK = 0.085f
    const val REACH = 0.12f

    /**
     * Fills [out] (4: the bend's axis in bind space, unit, and its full angle in radians) from a hair part's model
     * matrix [m] at [o] (column-major mat4, bind to world).
     */
    fun axisAngle(m: FloatArray, o: Int, out: FloatArray) {
        // gravity (world -y) in the part's bind frame: R^T (0, -1, 0)
        val gx = -m[o + 1]; val gy = -m[o + 5]; val gz = -m[o + 9]
        // rest down (0, -1, 0) x g
        var ax = -gz; var az = gx
        val n = sqrt(ax * ax + az * az)
        val angle = acos((-gy).coerceIn(-1f, 1f)) * STIFF
        if (n < 1e-6f) { out[0] = 1f; out[1] = 0f; out[2] = 0f; out[3] = 0f; return }
        ax /= n; az /= n
        out[0] = ax; out[1] = 0f; out[2] = az; out[3] = angle
    }

    /** How much a bind-space point behind the head bends (0 at the root's plane and in front, 1 from [REACH] behind). */
    fun weight(z: Float, centreZ: Float): Float {
        val t = ((centreZ - ROOT_BACK - z) / REACH).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    /** Bends bind point ([x], [y], [z]) by [aa] ([axisAngle]) about the root behind [c] (the head's centre) into [out] at [oo]. */
    fun bend(x: Float, y: Float, z: Float, c: FloatArray, aa: FloatArray, out: FloatArray, oo: Int) {
        val w = weight(z, c[2])
        val ang = aa[3] * w
        val rx = c[0]; val ry = c[1]; val rz = c[2] - ROOT_BACK
        val px = x - rx; val py = y - ry; val pz = z - rz
        val kx = aa[0]; val ky = aa[1]; val kz = aa[2]
        val cs = cos(ang); val sn = sin(ang)
        val d = kx * px + ky * py + kz * pz
        val cx = ky * pz - kz * py; val cy = kz * px - kx * pz; val cz = kx * py - ky * px
        out[oo] = rx + px * cs + cx * sn + kx * d * (1 - cs)
        out[oo + 1] = ry + py * cs + cy * sn + ky * d * (1 - cs)
        out[oo + 2] = rz + pz * cs + cz * sn + kz * d * (1 - cs)
    }

    /** GLSL for the hair vertex shader (uniforms uSag = axis + angle, uCenter = the head's centre). */
    val GLSL = """
const float SAG_ROOT_BACK = ${ROOT_BACK};
const float SAG_REACH = ${REACH};
uniform vec4 uSag;
vec3 sagRot(vec3 v, float a) {
    vec3 k = uSag.xyz;
    float c = cos(a); float s = sin(a);
    return v * c + cross(k, v) * s + k * dot(k, v) * (1.0 - c);
}
"""
}
