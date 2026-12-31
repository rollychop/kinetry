package app.klabs.kinetry.core.render3d

import org.junit.Test
import kotlin.math.sqrt
import kotlin.test.assertTrue

/** Our dumbbell mesh: closed-looking, triangles wound counter-clockwise outward (normals agree), in its reach. */
class PropMeshTest {
    @Test
    fun dumbbellIsWoundOutwardAndFitsItsReach() {
        val m = PropMesh.dumbbell()
        val v = m.vertices; val ix = m.indices
        var bad = 0
        for (t in 0 until ix.size / 3) {
            val a = 6 * ix[3 * t]; val b = 6 * ix[3 * t + 1]; val c = 6 * ix[3 * t + 2]
            val ux = v[b] - v[a]; val uy = v[b + 1] - v[a + 1]; val uz = v[b + 2] - v[a + 2]
            val wx = v[c] - v[a]; val wy = v[c + 1] - v[a + 1]; val wz = v[c + 2] - v[a + 2]
            val nx = uy * wz - uz * wy; val ny = uz * wx - ux * wz; val nz = ux * wy - uy * wx
            if (nx * v[a + 3] + ny * v[a + 4] + nz * v[a + 5] <= 0) bad++
        }
        var reach = 0f
        for (i in 0 until v.size / 6) reach = maxOf(reach, sqrt(v[6 * i] * v[6 * i] + v[6 * i + 1] * v[6 * i + 1] + v[6 * i + 2] * v[6 * i + 2]))
        println("dumbbell: ${v.size / 6} vertices, ${ix.size / 3} triangles, $bad wound inward, reach ${"%.3f".format(reach)} m")
        assertTrue(bad == 0, "$bad triangles wound against their normals")
        assertTrue(reach <= PropMesh.REACH, "reach $reach")
        assertTrue(m.handleIndexCount in 1 until ix.size)
    }
}
