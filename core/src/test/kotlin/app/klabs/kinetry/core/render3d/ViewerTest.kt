package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.human3d.TestMoves
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The orbit camera's limits and the viewer clock's frame decisions (pure, no GL). */
class ViewerTest {
    private val clip = TestMoves.SQUAT

    @Test fun pitchAndZoomStayInTheirRanges() {
        val c = OrbitCamera()
        c.drag(0f, 500f); assertEquals(85f, c.pitch)
        c.drag(0f, -500f); assertEquals(-5f, c.pitch)
        c.zoomBy(100f); assertEquals(3f, c.zoom)
        c.zoomBy(0.0001f); assertEquals(0.6f, c.zoom)
        c.drag(1000f, 0f); assertEquals(OrbitCamera.DEFAULT_YAW + 1000f, c.yaw) // unlimited: 360 and beyond
    }

    @Test fun theCameraNeverEntersTheBodysSphere() {
        val c = OrbitCamera().apply { setFit(0f, 0.8f, 0f, 1.0f); aspect = 0.45f }
        for (z in listOf(0.6f, 1f, 2f, 3f)) {
            c.setZoom(z)
            val e = FloatArray(3); c.eye(e)
            val d = kotlin.math.sqrt(e[0] * e[0] + (e[1] - 0.8f) * (e[1] - 0.8f) + e[2] * e[2])
            assertTrue("zoom $z: eye $d m from the centre", d > 1.0f)
        }
        // at 1x the whole sphere fits both ways, portrait and landscape
        for (aspect in listOf(0.45f, 4f / 3f, 2f)) {
            c.aspect = aspect; c.setZoom(1f)
            val vp = FloatArray(16); val eye = FloatArray(3)
            c.viewProj(vp, 0, eye)
            val out = FloatArray(4)
            // extreme points of the sphere along the screen axes stay inside clip space
            for (yaw in 0 until 360 step 30) for (dy in listOf(-1f, 1f)) {
                val a = Math.toRadians(yaw.toDouble())
                for ((px, py, pz) in listOf(Triple(kotlin.math.cos(a).toFloat(), 0f, kotlin.math.sin(a).toFloat()), Triple(0f, dy, 0f))) {
                    Mat4.transform(vp, 0, px, 0.8f + py, pz, out)
                    assertTrue("aspect $aspect: x ${out[0] / out[3]}", abs(out[0] / out[3]) <= 1f)
                    assertTrue("aspect $aspect: y ${out[1] / out[3]}", abs(out[1] / out[3]) <= 1f)
                }
            }
        }
    }

    @Test fun theCylinderFitKeepsItsSizeAsTheViewTurnsAndFillsTheFrame() {
        val c = OrbitCamera().apply { setFit(floatArrayOf(0f, 0.85f, 0f, 1.0f, 0f, 1.7f, 0.45f)); aspect = 4f / 3f }
        val d0 = c.distance()
        c.drag(137f, 0f)
        assertEquals("yaw never changes the framing", d0, c.distance(), 1e-4f)
        // the body's top and bottom are near the frame's edges at 1x (no wasted margin) yet inside
        val vp = FloatArray(16); val eye = FloatArray(3); val out = FloatArray(4)
        c.viewProj(vp, 0, eye)
        var top = -1f; var bottom = 1f
        for (k in 0 until 36) {
            val a = Math.toRadians(k * 10.0)
            for (y in listOf(0f, 1.7f)) {
                Mat4.transform(vp, 0, 0.45f * kotlin.math.cos(a).toFloat(), y, 0.45f * kotlin.math.sin(a).toFloat(), out)
                val ny = out[1] / out[3]; val nx = out[0] / out[3]
                assertTrue(abs(nx) <= 1f && abs(ny) <= 1f)
                top = maxOf(top, ny); bottom = minOf(bottom, ny)
            }
        }
        assertTrue("fills $bottom..$top", top - bottom > 1.6f)
    }

    @Test fun presetsTakeTheShortWayAndFlingsStop() {
        val c = OrbitCamera()
        c.drag(700f, 0f) // yaw 730
        c.preset(OrbitCamera.Preset.BACK, instant = true)
        assertEquals(720f + 180f, c.yaw) // nearest equivalent of 180
        assertEquals(OrbitCamera.Preset.BACK, c.facing())
        c.fling(400f)
        var t = 0
        while (c.moving && t < 600) { c.step(1 / 60f); t++ }
        assertFalse(c.moving)
        assertTrue("a fling settles in under 4 s ($t frames)", t < 240)
        c.reset(instant = false)
        repeat(120) { c.step(1 / 60f) }
        assertEquals(1f, c.zoom, 1e-3f); assertEquals(OrbitCamera.DEFAULT_PITCH, c.pitch, 0.1f)
    }

    @Test fun playingDrawsEveryVsyncAt60AndEveryOtherAt120() {
        val v = ViewerController(clip, reduceMotion = false)
        var t = 1_000_000_000L; var drawn = 0
        repeat(120) { if (v.frame(t).draw) drawn++; t += 16_666_667L }
        assertEquals(120, drawn)
        drawn = 0
        repeat(240) { if (v.frame(t).draw) drawn++; t += 8_333_333L } // a 120 Hz screen, 2 s
        assertEquals(120.0, drawn.toDouble(), 2.0)
        v.fpsCap = 30; drawn = 0
        repeat(120) { if (v.frame(t).draw) drawn++; t += 16_666_667L }
        assertEquals(60.0, drawn.toDouble(), 2.0)
    }

    @Test fun pausedAndStillMeansNoFramesUntilAnInput() {
        var woke = 0
        val v = ViewerController(clip, reduceMotion = false) { woke++ }
        var t = 1_000_000_000L
        v.setPlaying(false)
        val first = v.frame(t); t += 16_666_667L
        assertTrue(first.draw && first.pose)
        val idle = v.frame(t); t += 16_666_667L
        assertFalse(idle.draw); assertFalse(idle.keepTicking)
        v.drag(10f, 0f)
        assertTrue(woke >= 2)
        val d = v.frame(t)
        assertTrue(d.draw); assertFalse("a camera-only frame keeps the pose", d.pose)
    }

    @Test fun halfSpeedAndReduceMotion() {
        val v = ViewerController(clip, reduceMotion = false)
        var t = 1_000_000_000L
        v.frame(t)
        v.setHalfSpeed(true)
        repeat(60) { t += 16_666_667L; v.frame(t) }
        assertEquals(0.5, v.time, 0.01)
        val still = ViewerController(clip, reduceMotion = true)
        assertFalse(still.playing)
        assertEquals(ViewerController.bottomTime(clip), still.time, 1e-9)
        // the bottom of the squat: the pelvis well down
        assertTrue(app.klabs.kinetry.core.human3d.Pose3d().also { clip.evaluate(still.time, it, DoubleArray(12)) }.root[1] < -0.2)
        still.preset(OrbitCamera.Preset.SIDE)
        still.frame(t)
        assertEquals("Reduce motion jumps, no glide", 90f, still.camera.yaw)
    }

    @Test fun heatAndBatterySaverCapFramesAndSevereHeatHoldsTheMotion() {
        assertEquals(60, FramePolicy.fps(RenderTier.HIGH, false, 0))
        assertEquals(30, FramePolicy.fps(RenderTier.HIGH, true, 0))
        assertEquals(30, FramePolicy.fps(RenderTier.HIGH, false, FramePolicy.THERMAL_MODERATE))
        assertEquals(30, FramePolicy.fps(RenderTier.LOW, false, 0))
        assertFalse(FramePolicy.motionAllowed(FramePolicy.THERMAL_SEVERE))
        assertEquals(RenderTier.LOW, RenderTier.auto(2_000_000_000L, false))
        assertEquals(RenderTier.LOW, RenderTier.auto(8_000_000_000L, true))
        assertEquals(RenderTier.HIGH, RenderTier.auto(6_000_000_000L, false))
        val v = ViewerController(clip, reduceMotion = false)
        v.motionAllowed = false
        var t = 1_000_000_000L
        v.frame(t); t += 16_666_667L
        val d = v.frame(t)
        assertFalse(d.keepTicking)
        assertEquals(0.0, v.time, 0.0)
    }

    // ---- zoom focus (M2 review): pinch toward a point, 3x frames a face, never inside the clip's cylinder ----

    private val standing = floatArrayOf(0f, 0.86f, 0f, 1.0f, 0f, 1.72f, 0.36f)

    private fun ndc(c: OrbitCamera, x: Float, y: Float, z: Float): FloatArray {
        val vp = FloatArray(16); val e = FloatArray(3); val q = FloatArray(4)
        c.viewProj(vp, 0, e)
        Mat4.transform(vp, 0, x, y, z, q)
        return floatArrayOf(q[0] / q[3], q[1] / q[3])
    }

    @Test fun aPinchZoomsTowardTheFingersAndZoomingOutComesHome() {
        val c = OrbitCamera().apply { setFit(standing); aspect = 0.5f; preset(OrbitCamera.Preset.FRONT, true) }
        // the point under the fingers: on the plane through the target, at NDC (0.3, 0.6)
        val o = FloatArray(3); val d = FloatArray(3)
        c.ray(0.3f, 0.6f, o, d)
        val dist = c.distance()
        val fwd = FloatArray(3); c.ray(0f, 0f, FloatArray(3), fwd)
        val t = dist / (d[0] * fwd[0] + d[1] * fwd[1] + d[2] * fwd[2])
        val px = o[0] + d[0] * t; val py = o[1] + d[1] * t; val pz = o[2] + d[2] * t
        var z = 1f
        repeat(8) {
            c.zoomAt(1.12f, 0.3f, 0.6f); z *= 1.12f
            val n = ndc(c, px, py, pz)
            assertEquals("x stays under the fingers at ${c.zoom}x", 0.3f, n[0], 0.02f)
            assertEquals("y stays under the fingers at ${c.zoom}x", 0.6f, n[1], 0.02f)
        }
        assertTrue("the target moved toward the point", c.offY > 0.1f)
        // zooming out pulls it home: at 1x the target is the fit centre again
        while (c.zoom > 1f) c.zoomAt(0.9f, -0.8f, -0.8f)
        assertEquals(0f, c.offX, 1e-6f); assertEquals(0f, c.offY, 1e-6f); assertEquals(0f, c.offZ, 1e-6f)
    }

    @Test fun threeTimesFramesTheFaceOfAStandingBody() {
        for (aspect in listOf(0.46f, 4f / 3f, 2f)) {
            val c = OrbitCamera().apply { setFit(standing); this.aspect = aspect; preset(OrbitCamera.Preset.FRONT, true) }
            c.setZoom(3f)
            c.setTarget(0f, 1.6f, 0.03f, instant = true)
            val top = ndc(c, 0f, 1.72f, 0.0f); val chin = ndc(c, 0f, 1.47f, 0.08f)
            val left = ndc(c, -0.08f, 1.6f, 0.05f); val right = ndc(c, 0.08f, 1.6f, 0.05f)
            for (p in listOf(top, chin, left, right)) assertTrue("aspect $aspect: ${p.toList()} in view", abs(p[0]) < 1f && abs(p[1]) < 1f)
            assertTrue("aspect $aspect: the face fills the view (${top[1] - chin[1]})", top[1] - chin[1] > 0.9f)
        }
    }

    @Test fun theCameraStaysOutsideTheClipsCylinderWhereverItLooks() {
        val c = OrbitCamera().apply { setFit(standing); aspect = 0.5f }
        val rnd = java.util.Random(7)
        val e = FloatArray(3)
        repeat(4000) {
            c.drag(rnd.nextFloat() * 360f, (rnd.nextFloat() - 0.5f) * 200f)
            c.setZoom(0.6f + rnd.nextFloat() * 2.4f)
            c.setTarget((rnd.nextFloat() - 0.5f) * 2f, rnd.nextFloat() * 2f, (rnd.nextFloat() - 0.5f) * 2f, instant = true)
            c.eye(e)
            val h = kotlin.math.sqrt(e[0] * e[0] + e[2] * e[2])
            assertTrue("eye $h m from the axis at y ${e[1]}", h >= 0.36f + OrbitCamera.CYL_MARGIN - 1e-3f || e[1] >= 1.72f + OrbitCamera.CYL_MARGIN - 1e-3f)
        }
    }

    @Test fun glidesStartAndStopSmoothlyWithoutOvershoot() {
        val c = OrbitCamera().apply { setFit(standing); aspect = 0.5f }
        c.setZoom(3f); c.setTarget(0f, 1.6f, 0.05f, instant = true)
        c.reset(instant = false)
        var prev = c.zoom; var prevV = 0f; var maxJump = 0f; var frames = 0; var firstSpeed = Float.NaN
        while (c.moving && frames < 300) {
            c.step(1 / 60f); frames++
            val v = (c.zoom - prev) * 60f
            assertTrue("zoom only goes down (${c.zoom})", c.zoom <= prev + 1e-5f)
            maxJump = maxOf(maxJump, abs(v - prevV))
            if (firstSpeed.isNaN()) firstSpeed = abs(v)
            prev = c.zoom; prevV = v
        }
        assertEquals(1f, c.zoom, 1e-4f); assertEquals(0f, c.offY, 1e-4f)
        assertTrue("settles in under a second ($frames frames)", frames < 60)
        // a spring, not an exponential: the speed builds up over a few frames instead of jumping at once (an
        // exponential glide with a 0.12 s time constant would start at about 15 x/s)
        assertTrue("first frame at $firstSpeed x/s", firstSpeed < 3f)
        assertTrue("speed changes by at most $maxJump x/s a frame", maxJump < 5f)
    }

    @Test fun aDoubleTapIsHandedToTheRendererAndKeepsTheClockTicking() {
        val v = ViewerController(clip, reduceMotion = false)
        v.setPlaying(false)
        var t = 1_000_000_000L
        v.frame(t); t += 16_666_667L
        v.doubleTap(0.1f, 0.4f)
        val d = v.frame(t)
        assertTrue(d.draw && d.keepTicking && v.camera.pickPending)
        assertEquals(0.4f, v.camera.pickY)
        v.camera.pickDone(); v.reset()
        v.frame(t + 16_666_667L)
        assertFalse(v.camera.pickPending)
    }
}
