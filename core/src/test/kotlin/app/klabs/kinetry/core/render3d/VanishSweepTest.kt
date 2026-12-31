package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.human3d.H3dPacks
import app.klabs.kinetry.core.human3d.KMesh
import app.klabs.kinetry.core.human3d.TestMoves
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import java.io.File

/**
 * Rohit's release-18 bug ("I was able drag and hide model", Push-up, full screen): every 3D move on both bodies,
 * from every preset dragged as low as it goes, slowly and in one swipe, spun, flung, zoomed out and in, inline and
 * full screen (also at big text): the eye stays above the floor (drawn opaque with depth, so an eye under it hid the
 * body), every posed vertex is in frame at 1× and under, and some of the body is in frame at any zoom; Reset frames
 * the whole body again. Driven through the renderer's own camera step ([HumanRenderer.aim] on [FakeGles]: its fit,
 * and the zoom keeping a joint in frame), LOD1.
 */
class VanishSweepTest {
    /** (width, height, inset top, inset bottom): inline card, full screen, full screen at big text. */
    private val views = listOf(Quad(400, 300, 0f, 0f), Quad(1080, 2340, 0.11f, 0.27f), Quad(1080, 2340, 0.11f, 0.44f))
    private data class Quad(val w: Int, val h: Int, val top: Float, val bottom: Float)

    private fun bytes(name: String): ByteArray = File(H3dPacks.dir, name).readBytes()

    private fun renderer(sex: String) = HumanRenderer(FakeGles()).also {
        it.setup(HumanRenderer.Assets(
            H3dPacks.mesh(sex, 1), sex, Ktx1.read(bytes("body-$sex/albedo.ktx")), StudioProbe.read(bytes("studio-probe.kprb")),
            skinMask = Ktx1.read(bytes("body-$sex/skinmask.ktx")), skinSrgb = intArrayOf(196, 148, 120),
            parts = listOf(
                HumanRenderer.Part(HumanRenderer.Part.Kind.HAIR, KMesh.read(bytes("body-$sex/body-$sex-hair.kmesh")), Ktx1.read(bytes("body-$sex/hair.ktx"))),
                HumanRenderer.Part(HumanRenderer.Part.Kind.EYES, KMesh.read(bytes("body-$sex/body-$sex-eyes.kmesh")), Ktx1.read(bytes("body-$sex/eyes.ktx"))),
            ),
            prop = KProp.read(TestMoves.propFile().readBytes()),
        ))
    }

    private val vp = FloatArray(16); private val e = FloatArray(3); private val q = FloatArray(4)

    /** Share of the posed body's vertices in frame (in front of the near plane, inside x and the free band). */
    private fun inFrame(c: OrbitCamera, body: PosedBody): Double {
        c.viewProj(vp, 0, e)
        val v = body.vertices; val n = body.mesh.vertexCount
        var k = 0
        for (i in 0 until n) {
            Mat4.transform(vp, 0, v[6 * i], v[6 * i + 1], v[6 * i + 2], q)
            if (q[3] <= OrbitCamera.NEAR) continue
            val nx = q[0] / q[3]; val by = c.bandY(q[1] / q[3])
            if (nx in -1f..1f && by in -1f..1f) k++
        }
        return k.toDouble() / n
    }

    @Test fun noDragFlingOrZoomHidesAnyMoveOnEitherBody() {
        H3dPacks.require()
        val moves = TestMoves.ids
        assertTrue("every 3D move (${moves.size})", moves.size >= 17)
        val need = OrbitCamera.FLOOR_LEVEL + OrbitCamera.EYE_FLOOR_CLEAR - 1e-3f
        var views = 0
        for (sx in listOf("f", "m")) {
            val r = renderer(sx)
            val body = r.body
            for (id in moves) {
                // the LOD this sweep draws plays its own bake
                val m = TestMoves.load(id, sx, 1)
                r.setClip(m)
                for (t in listOf(0.0, m.period / 3, ViewerController.bottomTime(m))) {
                    r.pose(t)
                    for (v in this.views) {
                        val c = OrbitCamera().apply { insetTop = v.top; insetBottom = v.bottom }
                        fun frame(dt: Float) { c.step(dt); r.aim(v.w, v.h, c) }
                        r.aim(v.w, v.h, c)
                        for (p in OrbitCamera.Preset.entries) for (z in listOf(0.6f, 1f, 3f)) for (how in 0 until 4) {
                            c.reset(true); c.preset(p, true); c.setZoom(z); r.aim(v.w, v.h, c)
                            when (how) {
                                0 -> c.drag(0f, -500f) // one swipe up: as low as it goes
                                1 -> repeat(60) { c.drag(-3f, -0.4f); frame(1 / 60f) } // a slow drag down while turning
                                2 -> { c.drag(0f, -500f); c.fling(-720f); repeat(30) { frame(1 / 60f) } } // a fling at the bottom
                                else -> { c.drag(0f, -500f); c.zoomBy(if (z < 1f) 5f else 0.2f); repeat(90) { frame(1 / 60f) } } // the +/- zoom glide
                            }
                            frame(1 / 60f)
                            c.eye(e)
                            val what = "$sx ${m.id} t $t view $v $p zoom $z how $how: eye y ${e[1]} pitch ${c.pitch} zoom now ${c.zoom}"
                            assertTrue(what, e.all { it.isFinite() } && e[1] >= need)
                            val f = inFrame(c, body)
                            if (c.zoom <= 1f) assertTrue("$what: ${100 * f} % in frame", f >= 0.999)
                            else assertTrue("$what: ${100 * f} % in frame", f >= 0.003) // above 1x a part fills the view: under 1 % of the vertices at 3x in the big-text band
                            views++
                        }
                        // Reset brings the whole body back from the worst view
                        c.reset(false); var n = 0; while (c.moving && n < 600) { frame(1 / 60f); n++ }
                        assertTrue("$sx ${m.id} view $v after reset", inFrame(c, body) >= 0.999)
                        assertTrue("$sx ${m.id} view $v: reset brings the target home (${c.offX}, ${c.offY}, ${c.offZ}) at ${c.zoom}x",
                            abs(c.offX) + abs(c.offY) + abs(c.offZ) < 1e-3f && abs(c.zoom - 1f) < 1e-3f)
                    }
                }
            }
            r.release()
        }
        assertTrue("$views views", views > 10_000)
    }
}
