package app.klabs.kinetry.core.render3d

import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The ponytail's gravity bend (HairSag; UI critique 10): still when upright, hanging toward the floor when prone. */
class HairSagTest {
    /** Column-major mat4: a turn of [deg] about +X (the head bowing forward), no translation. */
    private fun bow(deg: Double): FloatArray {
        val a = Math.toRadians(deg); val c = cos(a).toFloat(); val s = sin(a).toFloat()
        return floatArrayOf(1f, 0f, 0f, 0f, 0f, c, s, 0f, 0f, -s, c, 0f, 0f, 0f, 0f, 1f)
    }

    private fun world(m: FloatArray, p: FloatArray) = floatArrayOf(
        m[0] * p[0] + m[4] * p[1] + m[8] * p[2], m[1] * p[0] + m[5] * p[1] + m[9] * p[2], m[2] * p[0] + m[6] * p[1] + m[10] * p[2],
    )

    @Test fun upright_noBend_prone_tailHangs() {
        val centre = floatArrayOf(0f, 1.6f, 0f)
        val aa = FloatArray(4)
        HairSag.axisAngle(bow(0.0), 0, aa)
        assertEquals(0f, aa[3], 1e-6f)
        // a tail tip 20 cm behind and 10 cm below the head's centre
        val tip = floatArrayOf(0f, 1.5f, -0.2f)
        val out = FloatArray(3)
        HairSag.bend(tip[0], tip[1], tip[2], centre, aa, out, 0)
        for (k in 0 until 3) assertEquals(tip[k], out[k], 1e-6f)
        // prone (head bowed 80 deg, as in a push-up): the tail swings toward the floor
        val m = bow(80.0)
        HairSag.axisAngle(m, 0, aa)
        assertEquals(80 * HairSag.STIFF, Math.toDegrees(aa[3].toDouble()).toFloat(), 0.5f)
        HairSag.bend(tip[0], tip[1], tip[2], centre, aa, out, 0)
        val rigid = world(m, floatArrayOf(tip[0] - centre[0], tip[1] - centre[1], tip[2] - centre[2]))
        val bent = world(m, floatArrayOf(out[0] - centre[0], out[1] - centre[1], out[2] - centre[2]))
        println("hair sag: tip ${"%.3f".format(rigid[1])} m -> ${"%.3f".format(bent[1])} m (from the head's centre)")
        assertTrue(bent[1] < rigid[1] - 0.05f, "prone tail drops at least 5 cm: ${rigid[1]} -> ${bent[1]}")
        // the root (at the back of the head) does not move
        HairSag.bend(0f, 1.6f, -HairSag.ROOT_BACK, centre, aa, out, 0)
        assertEquals(-HairSag.ROOT_BACK, out[2], 1e-6f); assertEquals(1.6f, out[1], 1e-6f)
    }
}
