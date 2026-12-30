package app.klabs.kinetry.core.render3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Rohit's release-18 bug: on Push-up (full screen, Back) a drag down hid the body; only the shadow's edge showed at
 * the horizon. A lying move's fit is low (centre 0.2-0.4 m) and wide (so framed from 4-8 m), and at the −5° pitch
 * floor the eye sank 6-55 cm under the floor, which is drawn opaque with depth: it covered the whole body. The camera
 * now keeps the eye [OrbitCamera.EYE_FLOOR_CLEAR] above the floor. Pure maths, no packs (fits as PosedBody.clipBounds
 * gives them for the female body; the pack-backed sweep is VanishSweepTest).
 */
class CameraFloorTest {
    private val pushUp = floatArrayOf(0f, 0.35f, 0.80f, 0.92f, 0f, 0.71f, 0.88f)
    private val plank = floatArrayOf(0f, 0.21f, 0.87f, 0.94f, 0f, 0.42f, 0.92f)
    private val kneePushUp = floatArrayOf(0f, 0.38f, 0.39f, 0.80f, 0f, 0.76f, 0.79f)
    private val squat = floatArrayOf(0f, 0.86f, 0.22f, 0.92f, 0f, 1.72f, 0.63f)
    private val lying = listOf(pushUp, plank, kneePushUp)

    /** (aspect, inset top, inset bottom): inline card, full screen, full screen at big text, landscape. */
    private val views = listOf(Triple(4f / 3f, 0f, 0f), Triple(1080f / 2340f, 0.11f, 0.27f), Triple(1080f / 2340f, 0.11f, 0.44f), Triple(2340f / 1080f, 0.1f, 0.3f))

    private fun cam(fit: FloatArray, v: Triple<Float, Float, Float>) = OrbitCamera().apply {
        aspect = v.first; insetTop = v.second; insetBottom = v.third; setFit(fit)
    }

    private fun settle(c: OrbitCamera) { var n = 0; while (c.moving && n < 2000) { c.step(1 / 60f); n++ } }

    private fun eyeY(c: OrbitCamera): Float { val e = FloatArray(3); c.eye(e); return e[1] }

    private val need = OrbitCamera.FLOOR_LEVEL + OrbitCamera.EYE_FLOOR_CLEAR - 1e-3f

    /** Every point of the clip cylinder's rims projects inside the free band, in front of the eye. */
    private fun assertCylinderInView(c: OrbitCamera, what: String) {
        val vp = FloatArray(16); val e = FloatArray(3); val q = FloatArray(4)
        c.viewProj(vp, 0, e)
        for (rim in listOf(c.bottomY, c.topY)) for (k in 0 until 24) {
            val a = 2 * PI * k / 24
            Mat4.transform(vp, 0, c.cx + c.radiusXZ * cos(a).toFloat(), rim, c.cz + c.radiusXZ * sin(a).toFloat(), q)
            assertTrue("$what: rim point behind the eye", q[3] > 0f)
            val nx = q[0] / q[3]; val by = c.bandY(q[1] / q[3])
            assertTrue("$what: rim point out of frame ($nx, $by)", nx in -1.001f..1.001f && by in -1.001f..1.001f)
        }
    }

    @Test fun aDragDownFromEveryPresetKeepsTheEyeAboveTheFloor() {
        for (fit in lying + listOf(squat)) for (v in views) for (p in OrbitCamera.Preset.entries) for (z in listOf(0.6f, 1f, 2f, 3f)) {
            val c = cam(fit, v)
            c.preset(p, instant = true); c.setZoom(z)
            c.drag(0f, -500f)
            val what = "fit y ${fit[1]} view $v $p zoom $z: eye y ${eyeY(c)} pitch ${c.pitch}"
            assertTrue(what, eyeY(c) >= need)
            assertTrue(what, c.pitch >= OrbitCamera.MIN_PITCH && c.pitch <= OrbitCamera.MAX_PITCH)
            if (z <= 1f) assertCylinderInView(c, what)
            // a slow drag down, frame by frame, as a finger does
            c.preset(p, instant = true)
            repeat(120) { c.drag(0.3f, -0.5f); c.step(1 / 60f); assertTrue(what, eyeY(c) >= need) }
        }
    }

    @Test fun standingMovesStillReachTheLowestPitch() {
        for (v in views) for (z in listOf(0.6f, 1f, 3f)) {
            val c = cam(squat, v); c.setZoom(z)
            assertEquals(OrbitCamera.MIN_PITCH, c.floorPitch(), 0f)
            c.drag(0f, -500f)
            assertEquals(OrbitCamera.MIN_PITCH, c.pitch, 0f)
        }
    }

    @Test fun theFloorPitchIsTheLowestSafeOne() {
        fun eyeAt(c: OrbitCamera, p: Float) = c.cy + c.offY + c.distance(p) * sin(p * PI.toFloat() / 180f)
        var raised = 0
        for (fit in lying) for (v in views) for (z in listOf(0.6f, 1f, 3f)) {
            val c = cam(fit, v); c.setZoom(z)
            val f = c.floorPitch()
            val clear = OrbitCamera.FLOOR_LEVEL + OrbitCamera.EYE_FLOOR_CLEAR
            assertTrue("eye at the floor pitch $f", eyeAt(c, f) >= clear - 1e-4f)
            if (f > OrbitCamera.MIN_PITCH) {
                raised++
                assertEquals("the eye sits on the clearance at $f", clear, eyeAt(c, f), 2e-3f)
                assertTrue("half a degree lower is under it", eyeAt(c, f - 0.5f) < clear)
            }
            // every pitch above the floor pitch is safe too (the clamp only keeps the pitch at or above it)
            var p = f
            while (p <= OrbitCamera.MAX_PITCH) { assertTrue("eye under the clearance at $p", eyeAt(c, p) >= clear - 1e-4f); p += 0.25f }
        }
        assertTrue("lying fits at 0.6-1x need a raised floor pitch ($raised)", raised >= 16)
    }

    @Test fun zoomingOutAtTheLowestPitchLiftsTheEye() {
        for (fit in lying) for (v in views) {
            val c = cam(fit, v)
            c.preset(OrbitCamera.Preset.BACK, true); c.setZoom(3f); c.drag(0f, -500f)
            // pinch out step by step (the eye backs away and would sink), and with a glide
            repeat(40) { c.zoomAt(0.95f, 0f, 0f); c.step(1 / 60f); assertTrue("pinch out: eye ${eyeY(c)}", eyeY(c) >= need) }
            c.setZoom(3f); c.drag(0f, -500f)
            c.zoomBy(0.2f)
            repeat(120) { c.step(1 / 60f); assertTrue("zoom glide: eye ${eyeY(c)}", eyeY(c) >= need) }
        }
    }

    @Test fun switchingFromAStandingToALyingMoveLiftsTheEye() {
        for (v in views) {
            val c = cam(squat, v)
            c.preset(OrbitCamera.Preset.BACK, true); c.setZoom(0.6f); c.drag(0f, -500f)
            assertEquals(OrbitCamera.MIN_PITCH, c.pitch, 0f)
            c.setFit(plank) // the renderer's aim() sets the fit every frame, right before the view-projection
            assertTrue("eye ${eyeY(c)}", eyeY(c) >= need)
        }
    }

    @Test fun flingsPresetsZoomAndBadInputNeverHideTheBodyAndResetBringsItBack() {
        val rnd = Random(18)
        for (v in views) {
            val c = cam(pushUp, v)
            repeat(3_000) {
                when (rnd.nextInt(9)) {
                    0 -> c.drag(rnd.nextFloat() * 720 - 360, rnd.nextFloat() * 200 - 100)
                    1 -> c.fling(rnd.nextFloat() * 4000 - 2000)
                    2 -> c.zoomAt(listOf(0.5f, 0.9f, 1.1f, 2f, Float.NaN).random(rnd), rnd.nextFloat() * 2 - 1, rnd.nextFloat() * 2 - 1)
                    3 -> c.preset(OrbitCamera.Preset.entries.random(rnd), rnd.nextBoolean())
                    4 -> c.setFit(lying.random(rnd))
                    5 -> c.drag(listOf(Float.NaN, Float.POSITIVE_INFINITY, 1f).random(rnd), listOf(Float.NaN, Float.NEGATIVE_INFINITY, -1f).random(rnd))
                    6 -> c.fling(Float.NaN)
                    7 -> c.setTarget(Float.NaN, 0.3f, 0f, rnd.nextBoolean())
                    else -> c.rotateBy(rnd.nextFloat() * 90 - 45, rnd.nextBoolean())
                }
                c.step(rnd.nextFloat() * 0.05f)
                val e = FloatArray(3); c.eye(e)
                assertTrue("finite eye ${e.toList()}", e.all { it.isFinite() })
                assertTrue("eye y ${e[1]} pitch ${c.pitch} zoom ${c.zoom}", e[1] >= need)
                assertTrue(c.yaw.isFinite() && c.pitch.isFinite() && c.zoom.isFinite())
            }
            c.reset(instant = false); settle(c)
            assertEquals(OrbitCamera.DEFAULT_PITCH, c.pitch, 0.06f)
            assertEquals(1f, c.zoom, 1e-3f)
            assertCylinderInView(c, "after reset, view $v")
        }
    }

    @Test fun theZoomButtonsZoomAboutTheFramedMiddleNotTheViewsCentre() {
        // full screen: the controls cover more at the bottom, so the view's centre is under the body's framed middle;
        // zooming there walked the target down toward the feet and the floor (release-18)
        for (v in views) for (fit in lying + listOf(squat)) {
            val c = cam(fit, v)
            repeat(6) { c.zoomBy(1.25f) }
            assertEquals("view $v: target y", 0f, c.offY, 1e-4f)
            assertEquals(0f, c.offX, 1e-4f); assertEquals(0f, c.offZ, 1e-4f)
            val ctl = ViewerController(app.klabs.kinetry.core.human3d.SquatClips.BODYWEIGHT, reduceMotion = true)
            ctl.camera.aspect = v.first; ctl.setInsets(v.second, v.third); ctl.camera.setFit(fit)
            var t = 1_000_000_000L
            ctl.frame(t)
            repeat(4) { ctl.zoom(1.5f); t += 16_666_667L; ctl.frame(t) }
            assertTrue("controller zoomed (${ctl.camera.zoom})", ctl.camera.zoom > 2.9f)
            assertEquals("controller, view $v: target y", 0f, ctl.camera.offY, 1e-4f)
        }
    }
}
