package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.human3d.SquatClips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Rohit (release-17): the body turned the wrong way under the finger. Pinned here: a drag to the right moves the
 * front of the body (the point facing the viewer) to the right on screen, like a turntable grabbed at its front; a
 * fling carries on the same way after lift-off; TalkBack's Turn left / Turn right match a left / right drag.
 * degPerPx as the inline card (0.45 / dp) and full screen (0.4 / dp) use them at density 2.75.
 */
class DragDirectionTest {
    private val clip = SquatClips.BODYWEIGHT
    private val views = mapOf("inline card" to 0.45f / 2.75f, "full screen" to 0.4f / 2.75f)
    private val vp = FloatArray(16)
    private val eye = FloatArray(3)
    private val clipOut = FloatArray(4)

    /** Screen x (NDC, + right) of the world point. */
    private fun screenX(c: OrbitCamera, x: Float, y: Float, z: Float): Float {
        c.viewProj(vp, 0, eye)
        Mat4.transform(vp, 0, x, y, z, clipOut)
        return clipOut[0] / clipOut[3]
    }

    /** The point of the fit cylinder that faces the camera at its current yaw (0.15 m out from the axis). */
    private fun facingPoint(c: OrbitCamera, out: FloatArray) {
        val yr = c.yaw * PI.toFloat() / 180f
        out[0] = c.cx + 0.15f * sin(yr); out[1] = c.cy; out[2] = c.cz + 0.15f * cos(yr)
    }

    private fun controller(startYaw: Float): Pair<ViewerController, LongArray> {
        val v = ViewerController(clip, reduceMotion = true)
        val t = longArrayOf(1_000_000_000L)
        v.camera.setFit(0f, 0.9f, 0f, 1f); v.camera.aspect = 0.75f
        v.restore(startYaw, OrbitCamera.DEFAULT_PITCH, 1f)
        v.frame(t[0])
        return v to t
    }

    private fun step(v: ViewerController, t: LongArray) { t[0] += 16_666_667L; v.frame(t[0]) }

    @Test fun aDragToTheRightMovesTheFrontOfTheBodyRightInBothViews() {
        for ((name, degPerPx) in views) for (start in listOf(0f, OrbitCamera.DEFAULT_YAW, 90f, 180f, -120f)) {
            val (v, t) = controller(start)
            val p = FloatArray(3); facingPoint(v.camera, p)
            val before = screenX(v.camera, p[0], p[1], p[2])
            v.dragScreen(40f, 0f, degPerPx) // finger 40 px to the right
            step(v, t)
            val after = screenX(v.camera, p[0], p[1], p[2])
            assertTrue("$name from yaw $start: facing point x $before → $after should go right", after > before + 1e-3f)
            // and back: finger to the left, the point goes left
            v.dragScreen(-80f, 0f, degPerPx)
            step(v, t)
            val back = screenX(v.camera, p[0], p[1], p[2])
            assertTrue("$name from yaw $start: left drag x $after → $back should go left", back < after - 1e-3f)
        }
    }

    @Test fun theBodysOwnFrontFollowsTheFingerFromTheFrontAndThreeQuarter() {
        for ((name, degPerPx) in views) for (start in listOf(0f, OrbitCamera.DEFAULT_YAW, -30f)) {
            val (v, t) = controller(start)
            // a point on the chest: the body faces +Z
            val before = screenX(v.camera, 0f, 1.3f, 0.15f)
            v.dragScreen(30f, 0f, degPerPx)
            step(v, t)
            val after = screenX(v.camera, 0f, 1.3f, 0.15f)
            assertTrue("$name from yaw $start: chest x $before → $after", after > before + 1e-3f)
        }
    }

    @Test fun aFlingCarriesOnTheWayTheFingerWent() {
        for ((name, degPerPx) in views) for (dir in listOf(1f, -1f)) {
            val (v, t) = controller(OrbitCamera.DEFAULT_YAW)
            val p = FloatArray(3); facingPoint(v.camera, p)
            v.dragScreen(dir * 10f, 0f, degPerPx); step(v, t)
            var last = screenX(v.camera, p[0], p[1], p[2])
            v.flingScreen(dir * 1500f, degPerPx) // lift-off at 1500 px/s
            var moved = 0
            repeat(20) {
                step(v, t)
                val x = screenX(v.camera, p[0], p[1], p[2])
                assertTrue("$name dir $dir frame $it: x $last → $x keeps the finger's way", (x - last) * dir >= -1e-6f)
                if ((x - last) * dir > 1e-5f) moved++
                last = x
            }
            assertTrue("$name dir $dir: the fling moved the body after lift-off ($moved frames)", moved >= 10)
        }
    }

    @Test fun talkBackTurnLeftAndRightMatchALeftAndARightDrag() {
        val (v, t) = controller(0f)
        val chest = floatArrayOf(0f, 1.3f, 0.15f)
        val x0 = screenX(v.camera, chest[0], chest[1], chest[2])
        v.turnRight(); repeat(120) { step(v, t) }
        val right = screenX(v.camera, chest[0], chest[1], chest[2])
        assertTrue("Turn right: chest $x0 → $right", right > x0 + 1e-3f)
        assertEquals("Turn right = the camera's yaw goes down 45°", -45f, v.camera.yaw, 0.01f)
        v.turnLeft(); repeat(120) { step(v, t) }
        v.turnLeft(); repeat(120) { step(v, t) }
        val left = screenX(v.camera, chest[0], chest[1], chest[2])
        assertTrue("Turn left: chest goes left of the start ($x0 → $left)", left < x0 - 1e-3f)
        // the drag and the action agree
        assertEquals(ViewerController.yawForDragPx(1f, 45f), -45f, 0f)
    }

    @Test fun fingerDownTipsTheTopTowardTheViewer() {
        // pitch + = the eye rises, the top of the head comes into view (as pulling the grabbed front down would)
        val (v, t) = controller(0f)
        val p0 = v.camera.pitch
        v.dragScreen(0f, 40f, 0.45f / 2.75f); step(v, t)
        assertTrue("finger down raises the eye: ${v.camera.pitch} > $p0", v.camera.pitch > p0)
    }
}
