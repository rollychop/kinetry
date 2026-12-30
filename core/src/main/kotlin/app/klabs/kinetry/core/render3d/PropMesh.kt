package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.human3d.Dumbbell

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Our own dumbbell (M3 props), built in code, never a downloaded file: a knurled-looking steel handle along local x
 * and two hexagonal rubber heads. Interleaved position + normal (6 floats per vertex) and 16-bit indices; the handle's
 * triangles come first ([handleIndexCount]), then the heads'.
 */
object PropMesh {
    /** Half the handle's length between the heads (m). */
    const val HALF_HANDLE = Dumbbell.HALF_HANDLE
    const val HANDLE_RADIUS = Dumbbell.HANDLE_RADIUS
    /** Each head's width along the handle and its corner radius (a 9-10 kg hex dumbbell's proportions). */
    const val PLATE_WIDTH = Dumbbell.PLATE_WIDTH
    const val PLATE_RADIUS = Dumbbell.PLATE_RADIUS
    /** Farthest point from the middle, for the framing. */
    const val REACH = 0.14

    class Mesh(val vertices: FloatArray, val indices: ShortArray, val handleIndexCount: Int)

    fun dumbbell(): Mesh {
        val v = ArrayList<Float>(); val ix = ArrayList<Short>()
        fun vert(x: Double, y: Double, z: Double, nx: Double, ny: Double, nz: Double): Int {
            v += x.toFloat(); v += y.toFloat(); v += z.toFloat(); v += nx.toFloat(); v += ny.toFloat(); v += nz.toFloat()
            return v.size / 6 - 1
        }
        fun tri(a: Int, b: Int, c: Int) { ix += a.toShort(); ix += b.toShort(); ix += c.toShort() }
        // handle: a smooth cylinder through both heads (16 sides)
        val n = 16
        val x0 = -(HALF_HANDLE + PLATE_WIDTH * 0.5); val x1 = -x0
        val ring0 = IntArray(n); val ring1 = IntArray(n)
        for (k in 0 until n) {
            val a = 2 * PI * k / n
            val cy = cos(a); val cz = sin(a)
            ring0[k] = vert(x0, HANDLE_RADIUS * cy, HANDLE_RADIUS * cz, 0.0, cy, cz)
            ring1[k] = vert(x1, HANDLE_RADIUS * cy, HANDLE_RADIUS * cz, 0.0, cy, cz)
        }
        for (k in 0 until n) {
            val k1 = (k + 1) % n
            tri(ring0[k], ring0[k1], ring1[k1]); tri(ring0[k], ring1[k1], ring1[k])
        }
        val handle = ix.size
        // heads: hexagonal prisms, flat-shaded (each face its own vertices), a flat side down like a real hex bell
        for (side in intArrayOf(-1, 1)) {
            val inner = side * HALF_HANDLE; val outer = side * (HALF_HANDLE + PLATE_WIDTH)
            val corners = Array(6) { k -> val a = PI / 6 + PI / 3 * k; doubleArrayOf(PLATE_RADIUS * cos(a), PLATE_RADIUS * sin(a)) }
            for (k in 0 until 6) {
                val p = corners[k]; val q = corners[(k + 1) % 6]
                val mx = (p[0] + q[0]) / 2; val mz = (p[1] + q[1]) / 2; val ml = kotlin.math.sqrt(mx * mx + mz * mz)
                val a = vert(inner, p[0], p[1], 0.0, mx / ml, mz / ml); val b = vert(inner, q[0], q[1], 0.0, mx / ml, mz / ml)
                val c = vert(outer, q[0], q[1], 0.0, mx / ml, mz / ml); val d = vert(outer, p[0], p[1], 0.0, mx / ml, mz / ml)
                if (side > 0) { tri(a, b, c); tri(a, c, d) } else { tri(a, c, b); tri(a, d, c) }
            }
            for ((x, nx) in listOf(inner to -side.toDouble(), outer to side.toDouble())) {
                val c = vert(x, 0.0, 0.0, nx, 0.0, 0.0)
                val ring = IntArray(6) { k -> vert(x, corners[k][0], corners[k][1], nx, 0.0, 0.0) }
                for (k in 0 until 6) {
                    val k1 = (k + 1) % 6
                    if (nx > 0) tri(c, ring[k], ring[k1]) else tri(c, ring[k1], ring[k])
                }
            }
        }
        return Mesh(v.toFloatArray(), ix.toShortArray(), handle)
    }
}
