package app.klabs.kinetry.core.render3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fix round 1 (UI critique 12): full screen frames the body in the band between the top bar and the bottom controls. */
class CameraInsetTest {
    private val fit = floatArrayOf(0f, 0.85f, 0f, 1f, -0.02f, 1.78f, 0.55f)

    private fun cam(top: Float, bottom: Float, aspect: Float) = OrbitCamera().apply {
        setFit(fit); this.aspect = aspect; insetTop = top; insetBottom = bottom
    }

    private fun ndc(vp: FloatArray, x: Float, y: Float, z: Float): FloatArray {
        val o = FloatArray(4); Mat4.transform(vp, 0, x, y, z, o)
        return floatArrayOf(o[0] / o[3], o[1] / o[3], o[2] / o[3])
    }

    @Test fun theWholeClipStaysInTheFreeBandFromEverySide() {
        for (aspect in listOf(0.45f, 0.56f, 1f)) for ((top, bottom) in listOf(0.08f to 0.3f, 0.12f to 0.35f, 0f to 0f)) {
            val c = cam(top, bottom, aspect)
            val vp = FloatArray(16); val eye = FloatArray(3)
            for (yaw in 0 until 360 step 30) {
                c.drag(30f, 0f)
                c.viewProj(vp, 0, eye)
                for (k in 0 until 24) for (y in listOf(fit[4], fit[5])) {
                    val a = 2 * Math.PI * k / 24
                    val p = ndc(vp, (fit[6] * Math.cos(a)).toFloat(), y, (fit[6] * Math.sin(a)).toFloat())
                    assertTrue("aspect $aspect insets $top/$bottom: y ${p[1]}", p[1] <= 1f - 2f * top + 1e-3f && p[1] >= -1f + 2f * bottom - 1e-3f)
                    assertTrue(p[0] in -1.001f..1.001f)
                }
            }
        }
    }

    @Test fun aPickRayGoesThroughThePixelItCameFromWithInsets() {
        val c = cam(0.1f, 0.3f, 0.5f)
        c.zoomAt(1.8f, 0.2f, -0.1f)
        val vp = FloatArray(16); val eye = FloatArray(3); c.viewProj(vp, 0, eye)
        val o = FloatArray(3); val d = FloatArray(3)
        for ((nx, ny) in listOf(0f to 0f, 0.5f to 0.6f, -0.7f to -0.8f)) {
            c.ray(nx, ny, o, d)
            val p = ndc(vp, o[0] + 2f * d[0], o[1] + 2f * d[1], o[2] + 2f * d[2])
            assertEquals(nx, p[0], 1e-3f); assertEquals(ny, p[1], 1e-3f)
        }
    }

    @Test fun insetsAreClampedAndZeroIsTheOldView() {
        val c = cam(0.9f, -1f, 1f)
        assertEquals(OrbitCamera.MAX_INSET, c.insetTop, 0f); assertEquals(0f, c.insetBottom, 0f)
        val a = cam(0f, 0f, 0.7f); val vp = FloatArray(16); val e = FloatArray(3); a.viewProj(vp, 0, e)
        val p = ndc(vp, fit[0], (fit[4] + fit[5]) / 2, fit[2])
        assertEquals(0f, p[1], 1e-4f)
    }
}
