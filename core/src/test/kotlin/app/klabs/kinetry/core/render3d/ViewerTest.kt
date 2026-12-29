package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.human3d.SquatClips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The orbit camera's limits and the viewer clock's frame decisions (pure, no GL). */
class ViewerTest {
    private val clip = SquatClips.BODYWEIGHT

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
        assertTrue(clip.knee.at(still.time) > 120.0)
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
}
