package app.klabs.kinetry.core.render3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Tester (M2): the orbit camera's maths at its edges: yaw round many turns both ways, zoom limits under any pinch
 * sequence, the pinch's point staying under the fingers, reset from any state, the eye never inside the clip's
 * cylinder, and the pick ray agreeing with the view-projection. Pure, no GL, no packs.
 */
class CameraEdgeTest {
    /** A squat clip's fit (7 values as PosedBody.clipBounds gives them): centre, sphere radius, y range, x-z radius. */
    private val fit = floatArrayOf(0f, 0.85f, 0.05f, 1.0f, -0.02f, 1.78f, 0.55f)

    private fun cam(aspect: Float = 0.5f) = OrbitCamera().apply { setFit(fit); this.aspect = aspect }

    private fun settle(c: OrbitCamera, maxSteps: Int = 600): Int {
        var n = 0
        while (c.moving && n < maxSteps) { c.step(1 / 60f); n++ }
        return n
    }

    private fun wrap360(d: Float) = ((d % 360f) + 360f) % 360f

    @Test fun facingIsRightAtAnyTurnCountBothWays() {
        val c = cam()
        val expect = mapOf(0f to OrbitCamera.Preset.FRONT, 45f to OrbitCamera.Preset.THREE_QUARTER, 90f to OrbitCamera.Preset.SIDE,
            180f to OrbitCamera.Preset.BACK, 270f to OrbitCamera.Preset.SIDE, 315f to OrbitCamera.Preset.THREE_QUARTER)
        for (turns in listOf(-200, -7, -1, 0, 1, 7, 200)) for ((deg, p) in expect) {
            c.reset(instant = true)
            c.drag(turns * 360f + deg - c.yaw, 0f)
            assertEquals("yaw ${c.yaw}", p, c.facing())
        }
        c.drag(0f, 80f)
        assertEquals(OrbitCamera.Preset.TOP, c.facing())
    }

    @Test fun presetsAndResetTakeTheShortWayAfterManyTurns() {
        val c = cam()
        for (turns in listOf(-120, -3, 3, 120)) for (start in listOf(-170f, -10f, 10f, 179f)) for (p in OrbitCamera.Preset.entries) {
            c.reset(instant = true)
            c.drag(turns * 360f + start - c.yaw, 0f)
            val y0 = c.yaw
            c.preset(p, instant = false)
            settle(c)
            assertTrue("$p from $y0 turned ${c.yaw - y0}", abs(c.yaw - y0) <= 180.01f)
            assertEquals("$p lands on its yaw", 0f, OrbitCamera.wrap180(c.yaw - p.yaw), 0.06f)
            assertEquals(p.pitch, c.pitch, 0.06f)
        }
    }

    @Test fun aLongFlingKeepsTurningSmoothlyAndStops() {
        val c = cam()
        c.fling(10_000f)
        assertEquals(OrbitCamera.MAX_FLING, c.yawVelocity)
        var prev = c.yaw; var maxStep = 0f; var n = 0
        while (c.moving && n < 10_000) { c.step(1 / 60f); maxStep = maxOf(maxStep, c.yaw - prev); prev = c.yaw; n++ }
        assertFalse(c.moving)
        assertTrue("one frame turned at most 12 deg ($maxStep)", maxStep <= OrbitCamera.MAX_FLING / 60f + 1e-3f)
        assertTrue("stops within 5 s ($n frames)", n < 300)
        // a fling the other way after many turns
        repeat(50) { c.fling(-720f); settle(c, 2000) }
        assertFalse(c.moving)
        assertTrue(c.yaw.isFinite())
    }

    @Test fun anyPinchSequenceKeepsZoomAndTargetInRange() {
        val rnd = Random(29)
        for (aspect in listOf(0.45f, 1f, 2.2f)) {
            val c = cam(aspect)
            repeat(2_000) {
                when (rnd.nextInt(6)) {
                    0 -> c.zoomAt(listOf(0f, 1e-6f, 0.5f, 0.97f, 1.03f, 2f, 1e6f, Float.POSITIVE_INFINITY).random(rnd), rnd.nextFloat() * 4 - 2, rnd.nextFloat() * 4 - 2)
                    1 -> c.drag(rnd.nextFloat() * 720 - 360, rnd.nextFloat() * 200 - 100)
                    2 -> c.step(rnd.nextFloat() * 0.2f)
                    3 -> c.setTarget(rnd.nextFloat() * 6 - 3, rnd.nextFloat() * 6 - 3, rnd.nextFloat() * 6 - 3, rnd.nextBoolean())
                    4 -> c.preset(OrbitCamera.Preset.entries.random(rnd), rnd.nextBoolean())
                    else -> c.fling(rnd.nextFloat() * 4000 - 2000)
                }
                c.step(1 / 60f)
                assertTrue("zoom ${c.zoom}", c.zoom in OrbitCamera.MIN_ZOOM..OrbitCamera.MAX_ZOOM)
                assertTrue("pitch ${c.pitch}", c.pitch in OrbitCamera.MIN_PITCH..OrbitCamera.MAX_PITCH)
                assertTrue("target off the cylinder: ${c.offX}, ${c.offZ}", sqrt(c.offX * c.offX + c.offZ * c.offZ) <= c.radiusXZ + 1e-3f)
                assertTrue("target y ${c.cy + c.offY}", c.cy + c.offY in c.bottomY - 1e-3f..c.topY + 1e-3f)
                val e = FloatArray(3); c.eye(e)
                assertTrue(e.all { it.isFinite() })
                val h = sqrt((e[0] - c.cx) * (e[0] - c.cx) + (e[2] - c.cz) * (e[2] - c.cz))
                assertTrue("eye inside the clip's cylinder (h $h, y ${e[1]})", h >= c.radiusXZ + OrbitCamera.CYL_MARGIN - 2e-3f || e[1] >= c.topY + OrbitCamera.CYL_MARGIN - 2e-3f)
            }
        }
    }

    /** Projects world ([x], [y], [z]) to NDC x, y. */
    private fun ndc(c: OrbitCamera, x: Float, y: Float, z: Float): FloatArray {
        val vp = FloatArray(16); val e = FloatArray(3); val q = FloatArray(4)
        c.viewProj(vp, 0, e)
        Mat4.transform(vp, 0, x, y, z, q)
        return floatArrayOf(q[0] / q[3], q[1] / q[3])
    }

    @Test fun thePinchPointStaysUnderTheFingersFromEverySide() {
        var checked = 0
        for (aspect in listOf(0.5f, 1.8f)) for (yaw in listOf(-135f, 0f, 30f, 90f, 200f)) for (pitch in listOf(-5f, 8f, 40f)) {
            for ((nx, ny) in listOf(0.3f to 0.4f, -0.5f to -0.2f, 0.1f to 0.6f)) {
                val c = cam(aspect)
                c.reset(instant = true)
                c.drag(yaw - c.yaw, pitch - c.pitch)
                // the world point under the fingers: on the ray through (nx, ny), at the target's depth
                val o = FloatArray(3); val d = FloatArray(3); c.ray(nx, ny, o, d)
                val tx = c.cx + c.offX; val ty = c.cy + c.offY; val tz = c.cz + c.offZ
                val fx = tx - o[0]; val fy = ty - o[1]; val fz = tz - o[2]
                val fl = sqrt(fx * fx + fy * fy + fz * fz)
                // depth along the view axis = distance; the ray's length to that plane
                val cosA = (d[0] * fx + d[1] * fy + d[2] * fz) / fl
                val s = fl / cosA
                val px = o[0] + d[0] * s; val py = o[1] + d[1] * s; val pz = o[2] + d[2] * s
                val before = ndc(c, px, py, pz)
                assertEquals(nx, before[0], 2e-3f); assertEquals(ny, before[1], 2e-3f)
                c.zoomAt(1.25f, nx, ny)
                settle(c)
                // only where nothing else moved the eye (the cylinder floor) or the target (the cylinder clamp)
                if (abs(c.distance() - c.baseDistance()) > 1e-4f) continue
                if (sqrt(c.offX * c.offX + c.offZ * c.offZ) >= c.radiusXZ - 1e-4f) continue
                if (c.cy + c.offY <= c.bottomY + 1e-4f || c.cy + c.offY >= c.topY - 1e-4f) continue
                val after = ndc(c, px, py, pz)
                assertEquals("yaw $yaw pitch $pitch aspect $aspect x", nx, after[0], 5e-3f)
                assertEquals("yaw $yaw pitch $pitch aspect $aspect y", ny, after[1], 5e-3f)
                checked++
            }
        }
        assertTrue("checked $checked views", checked >= 40)
    }

    @Test fun zoomingBackOutTo1xAlwaysComesHome() {
        val rnd = Random(4)
        val c = cam()
        repeat(200) {
            c.zoomAt(1f + rnd.nextFloat(), rnd.nextFloat() * 2 - 1, rnd.nextFloat() * 2 - 1)
            if (rnd.nextInt(4) == 0) c.zoomAt(0.9f, rnd.nextFloat() * 2 - 1, rnd.nextFloat() * 2 - 1)
            c.drag(rnd.nextFloat() * 90 - 45, rnd.nextFloat() * 20 - 10)
        }
        repeat(60) { c.zoomAt(0.9f, 0.7f, -0.7f) }
        settle(c)
        assertEquals(OrbitCamera.MIN_ZOOM, c.zoom, 1e-4f)
        assertEquals(0f, c.offX, 1e-5f); assertEquals(0f, c.offY, 1e-5f); assertEquals(0f, c.offZ, 1e-5f)
    }

    @Test fun resetGoesHomeFromAnyState() {
        val rnd = Random(11)
        for (instant in listOf(true, false)) repeat(40) {
            val c = cam()
            c.drag(rnd.nextFloat() * 5000 - 2500, rnd.nextFloat() * 90)
            c.zoomAt(1f + 2 * rnd.nextFloat(), rnd.nextFloat() * 2 - 1, rnd.nextFloat() * 2 - 1)
            c.focusOn(rnd.nextInt(100), 0.2f, 0.3f, 4, 0.5f, OrbitCamera.FOCUS_ZOOM, instant = rnd.nextBoolean())
            c.followPoint(0.1f, 1.6f, 0.1f)
            c.fling(rnd.nextFloat() * 1400 - 700)
            c.step(0.05f)
            val y0 = c.yaw
            c.reset(instant)
            val frames = settle(c)
            assertFalse(c.moving)
            assertTrue("glide took $frames frames", instant && frames == 0 || !instant && frames < 90)
            assertEquals(-1, c.followTri)
            assertEquals(OrbitCamera.DEFAULT_YAW, wrap360(c.yaw), 0.06f)
            assertTrue("reset turned ${c.yaw - y0}", abs(c.yaw - y0) <= 180.1f)
            assertEquals(OrbitCamera.DEFAULT_PITCH, c.pitch, 0.06f)
            assertEquals(1f, c.zoom, 1e-3f)
            assertEquals(0f, c.offX, 1e-3f); assertEquals(0f, c.offY, 1e-3f); assertEquals(0f, c.offZ, 1e-3f)
            // a follow point arriving after the reset (the renderer's next frame) moves nothing
            c.followPoint(0.3f, 1.7f, 0.2f)
            assertFalse(c.moving)
        }
    }

    @Test fun aDragDuringAGlideStopsTheTurnButTheZoomGoesOn() {
        val c = cam()
        c.reset(instant = true)
        c.focusOn(10, 0.3f, 0.3f, 4, 0.5f, OrbitCamera.FOCUS_ZOOM, instant = false)
        c.followPoint(0f, 1.6f, 0.1f)
        c.preset(OrbitCamera.Preset.BACK, instant = false)
        repeat(5) { c.step(1 / 60f) }
        c.drag(10f, 0f)
        val y = c.yaw
        settle(c)
        assertEquals("the drag holds the yaw", y, c.yaw, 1e-3f)
        assertEquals(OrbitCamera.FOCUS_ZOOM, c.zoom, 1e-3f)
    }

    @Test fun thePickRayGoesThroughThePixelItWasMadeFor() {
        val rnd = Random(5)
        for (aspect in listOf(0.45f, 1f, 2.1f)) repeat(60) {
            val c = cam(aspect)
            c.drag(rnd.nextFloat() * 720 - 360, rnd.nextFloat() * 90 - 5)
            c.zoomAt(0.6f + rnd.nextFloat() * 2.4f, rnd.nextFloat() * 2 - 1, rnd.nextFloat() * 2 - 1)
            settle(c)
            val nx = rnd.nextFloat() * 2 - 1; val ny = rnd.nextFloat() * 2 - 1
            val o = FloatArray(3); val d = FloatArray(3)
            c.ray(nx, ny, o, d)
            assertEquals(1f, sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]), 1e-4f)
            for (t in listOf(0.5f, 2f, 5f)) {
                val p = ndc(c, o[0] + d[0] * t, o[1] + d[1] * t, o[2] + d[2] * t)
                assertEquals("aspect $aspect x at $t m", nx, p[0], 2e-3f)
                assertEquals("aspect $aspect y at $t m", ny, p[1], 2e-3f)
            }
        }
    }

    @Test fun aFollowedPointOutsideTheClipIsClampedToItsCylinder() {
        val c = cam()
        c.focusOn(1, 0f, 0f, 4, 0f, OrbitCamera.FOCUS_ZOOM, instant = true)
        c.followPoint(5f, 9f, -5f)
        assertTrue(sqrt(c.offX * c.offX + c.offZ * c.offZ) <= c.radiusXZ + 1e-4f)
        assertEquals(c.topY, c.cy + c.offY, 1e-4f)
        c.followPoint(Float.MAX_VALUE, -Float.MAX_VALUE, 0f)
        assertTrue(c.offX.isFinite() && c.offY.isFinite() && c.offZ.isFinite())
    }

    @Test fun aSurfaceOfZeroHeightOrAHugeAspectKeepsTheViewFinite() {
        for (aspect in listOf(1e-4f, 0.01f, 100f, 5000f)) {
            val c = cam(aspect)
            for (p in OrbitCamera.Preset.entries) {
                c.preset(p, instant = true)
                for (z in listOf(0.6f, 1f, 3f)) {
                    c.setZoom(z)
                    val m = FloatArray(16); val e = FloatArray(3)
                    c.viewProj(m, 0, e)
                    assertTrue("aspect $aspect $p $z", m.all { it.isFinite() } && e.all { it.isFinite() })
                }
            }
        }
    }
}
