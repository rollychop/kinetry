package app.klabs.kinetry.human3d

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.render3d.Mat4
import app.klabs.kinetry.core.render3d.OrbitCamera
import app.klabs.kinetry.core.render3d.ViewerController
import app.klabs.kinetry.ui.theme.KinetryTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Rohit (release-17): "left right rotation is wrong direction". A real swipe on the inline card and on the full-screen
 * viewer: the front of the body (the point facing the viewer) moves the finger's way on screen, and keeps going that
 * way after lift-off (fling). TalkBack's Turn right / Turn left move it right / left too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h1800dp")
class Human3dDragTest {
    @get:Rule val rule = createComposeRule()
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private fun s(id: Int) = ctx.getString(id)
    private val poster = BitmapPainter(Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888).asImageBitmap())
    private var controller: ViewerController? = null
    private var t = 1_000_000_000L
    private val vp = FloatArray(16); private val eye = FloatArray(3); private val clipOut = FloatArray(4)

    @Composable
    private fun Header() {
        val packs = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))
        KinetryTheme(darkTheme = false) {
            CompositionLocalProvider(LocalH3dPoster provides H3dPosters(poster, poster), LocalH3dControllerSpy provides { c -> controller = c }) {
                Human3dHeader("Bodyweight squat", "squat", withoutWeight = false, source = packs, store = FakeSettings(Human3dSettings(body = Body.FEMALE)), gles3 = true) { m ->
                    Box(m.fillMaxWidth().height(200.dp)) { Text("DRAWING") }
                }
            }
        }
    }

    private fun views(): List<SemanticsNode> = rule.onAllNodes(SemanticsMatcher("3D view") { n ->
        n.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.any { it.startsWith("3D view of Bodyweight squat") }
    }).fetchSemanticsNodes()

    private fun nodeById(id: Int) = rule.onNode(SemanticsMatcher("node $id") { it.id == id })

    private fun step(c: ViewerController) { t += 16_666_667L; c.frame(t) }

    /** Screen x (NDC, + right) of the point facing the camera at [yaw] (0.15 m out from the fit axis). */
    private fun facingX(cam: OrbitCamera, yaw: Float): Float {
        val yr = yaw * PI.toFloat() / 180f
        cam.viewProj(vp, 0, eye)
        Mat4.transform(vp, 0, cam.cx + 0.15f * sin(yr), cam.cy, cam.cz + 0.15f * cos(yr), clipOut)
        return clipOut[0] / clipOut[3]
    }

    /** Swipes the node with [id] one way ([right]); checks the front follows the finger and the fling carries on. */
    private fun swipeAndCheck(view: String, id: Int, right: Boolean) {
        val c = controller ?: error("the tile made no controller")
        step(c); step(c) // settle any earlier input
        val yaw0 = c.camera.yaw
        val x0 = facingX(c.camera, yaw0)
        // 30 dp in 150 ms: a short turn (well under 90°, so the facing point's x keeps one direction) and a fling
        nodeById(id).performTouchInput {
            val d = (if (right) 1f else -1f) * 30.dp.toPx()
            swipe(start = center, end = Offset(center.x + d, center.y), durationMillis = 150)
        }
        rule.waitForIdle()
        step(c)
        val x1 = facingX(c.camera, yaw0)
        val dir = if (right) 1f else -1f
        assertTrue("$view, swipe ${if (right) "right" else "left"}: front x $x0 → $x1 goes with the finger", (x1 - x0) * dir > 1e-3f)
        // lift-off momentum: the next frames keep turning the same way
        val yawAfterDrag = c.camera.yaw
        var last = x1
        repeat(6) {
            step(c)
            val x = facingX(c.camera, yaw0)
            assertTrue("$view fling frame $it: $last → $x keeps the finger's way", (x - last) * dir >= -1e-6f)
            last = x
        }
        assertTrue("$view: a fling turned on after lift-off (yaw $yawAfterDrag → ${c.camera.yaw})", c.camera.yaw != yawAfterDrag)
        // let the fling die out before the next check
        repeat(300) { step(c) }
    }

    @Test fun inlineCardSwipesTurnTheFrontWithTheFinger() {
        rule.setContent { Header() }
        rule.waitForIdle()
        val inline = views().single()
        swipeAndCheck("inline card", inline.id, right = true)
        swipeAndCheck("inline card", inline.id, right = false)
    }

    @Test fun fullScreenSwipesTurnTheFrontWithTheFinger() {
        rule.setContent { Header() }
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(s(R.string.h3d_full_screen)))).performClick()
        rule.waitForIdle()
        // the full-screen viewer is the taller of the two views
        val full = views().maxBy { it.boundsInRoot.height }
        assertTrue("full screen is open (${views().size} views)", views().size >= 2 || full.boundsInRoot.height > 1000f)
        swipeAndCheck("full screen", full.id, right = true)
        swipeAndCheck("full screen", full.id, right = false)
    }

    @Test fun talkBackTurnRightAndLeftMoveTheFrontRightAndLeft() {
        rule.setContent { Header() }
        rule.waitForIdle()
        val c = controller!!
        val node = views().single()
        fun act(label: String) {
            val a = node.config[SemanticsActions.CustomActions].single { it.label == label }
            assertTrue(a.action())
            repeat(120) { step(c) } // the glide (or the jump with Reduce motion) settles
        }
        step(c)
        val yaw0 = c.camera.yaw
        val x0 = facingX(c.camera, yaw0)
        act(s(R.string.h3d_turn_right))
        val xr = facingX(c.camera, yaw0)
        assertTrue("Turn right: $x0 → $xr", xr > x0 + 1e-3f)
        act(s(R.string.h3d_turn_left)); act(s(R.string.h3d_turn_left))
        val xl = facingX(c.camera, yaw0)
        assertTrue("Turn left: $x0 → $xl", xl < x0 - 1e-3f)
    }
}
