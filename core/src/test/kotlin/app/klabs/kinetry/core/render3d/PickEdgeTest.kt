package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.human3d.H3dPacks
import app.klabs.kinetry.core.human3d.KMesh
import app.klabs.kinetry.core.human3d.TestMoves
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Tester (M2): double-tap picks the renderer resolves: the hair (ponytail, short hair at the crown), a double-tap
 * while the clip plays, and the renderer's own fit and follow staying finite in every tier. Uses the packs.
 */
class PickEdgeTest {
    private fun bytes(name: String): ByteArray { H3dPacks.require(); return File(H3dPacks.dir, name).readBytes() }

    private fun assets(sex: String, lod: Int = 0) = HumanRenderer.Assets(
        H3dPacks.mesh(sex, lod), sex, Ktx1.read(bytes("body-$sex/albedo.ktx")), StudioProbe.read(bytes("studio-probe.kprb")),
        skinMask = Ktx1.read(bytes("body-$sex/skinmask.ktx")), skinSrgb = intArrayOf(196, 148, 120),
        parts = listOf(
            HumanRenderer.Part(HumanRenderer.Part.Kind.HAIR, KMesh.read(bytes("body-$sex/body-$sex-hair.kmesh")), Ktx1.read(bytes("body-$sex/hair.ktx"))),
            HumanRenderer.Part(HumanRenderer.Part.Kind.EYES, KMesh.read(bytes("body-$sex/body-$sex-eyes.kmesh")), Ktx1.read(bytes("body-$sex/eyes.ktx"))),
        ),
    )

    private class Rig(sex: String, lod: Int = 0, outer: PickEdgeTest) {
        val squat = TestMoves.load("squat", sex, lod)
        val r = HumanRenderer(FakeGles()).also { it.setup(outer.assets(sex, lod)); it.setClip(squat) }
        val ctl = ViewerController(squat, reduceMotion = false)
        var t = 1_000_000_000L
        val w = 540; val h = 1080

        fun run(play: Boolean, max: Int = 240): Int {
            var n = 0
            do {
                t += 16_666_667L
                val d = ctl.frame(t)
                if (d.pose) r.pose(ctl.time)
                if (d.draw) r.draw(0, w, h, ctl.camera, HumanRenderer.Look.LIGHT)
                n++
            } while ((ctl.camera.moving || ctl.camera.pickPending || play) && n < max)
            return n
        }

        /** NDC of world point [p] in the current view. */
        fun ndc(p: FloatArray): FloatArray {
            val vp = FloatArray(16); val e = FloatArray(3); val q = FloatArray(4)
            ctl.camera.viewProj(vp, 0, e)
            Mat4.transform(vp, 0, p[0], p[1], p[2], q)
            return floatArrayOf(q[0] / q[3], q[1] / q[3])
        }

        /** The posed hair vertex furthest along ([dx], [dy], [dz]) from the head joint (world). */
        fun hairExtreme(dx: Float, dy: Float, dz: Float): FloatArray {
            val m = FloatArray(16)
            // the renderer sorts its parts by kind: eyes, then hair
            r.body.partMatrix(1, m, 0)
            val hair = r.body.parts[1]
            var best = -Float.MAX_VALUE; val out = FloatArray(3); val q = FloatArray(4)
            for (i in 0 until hair.vertexCount) {
                Mat4.transform(m, 0, hair.positions[3 * i].toFloat(), hair.positions[3 * i + 1].toFloat(), hair.positions[3 * i + 2].toFloat(), q)
                val s = q[0] * dx + q[1] * dy + q[2] * dz
                if (s > best) { best = s; out[0] = q[0]; out[1] = q[1]; out[2] = q[2] }
            }
            return out
        }
    }

    /**
     * A double-tap on the hair is a tap on the head: the raycast only knows the body mesh, so a ray through the
     * ponytail's tip (from behind or the side) or through short hair at the crown, above the scalp, lands on the
     * back or misses the body (a reset), never the head.
     */
    @Test fun aDoubleTapOnTheHairFocusesTheHead() {
        val miss = ArrayList<String>()
        fun tapHair(sex: String, p: OrbitCamera.Preset, dx: Float, dy: Float, dz: Float) {
            val rig = Rig(sex, outer = this)
            rig.ctl.setPlaying(false)
            rig.run(false)
            rig.ctl.preset(p); rig.run(false)
            val q = rig.ndc(rig.hairExtreme(dx, dy, dz))
            assertTrue("$sex $p: the hair point is on screen (${q[0]}, ${q[1]})", q[0] in -1f..1f && q[1] in -1f..1f)
            rig.ctl.doubleTap(q[0], q[1])
            rig.run(false)
            val cam = rig.ctl.camera
            if (cam.followTri < 0) miss += "$sex $p: a reset (the ray missed the body)"
            else if (!PosedBody.isHead(cam.followSeg)) miss += "$sex $p: focus on segment ${cam.followSeg}, not the head"
        }
        // the tail's lowest, furthest-back point, from behind and the side; the male crown from the front
        tapHair("f", OrbitCamera.Preset.BACK, 0f, -0.6f, -1f)
        // from the side the tail's lowest point is behind the upper arm (the ray meets the arm 0.2 m sooner: a tap
        // there is a tap on the arm), so tap its furthest-back point, which is in view (fix round 1)
        tapHair("f", OrbitCamera.Preset.SIDE, 0f, 0f, -1f)
        tapHair("m", OrbitCamera.Preset.FRONT, 0f, 1f, 0.2f)
        assertTrue(miss.joinToString("\n"), miss.isEmpty())
    }

    @Test fun aDoubleTapWhileTheClipPlaysFollowsThePartThroughTheLoopWithoutLeavingTheCylinder() {
        val rig = Rig("f", lod = 1, outer = this)
        rig.ctl.preset(OrbitCamera.Preset.SIDE)
        rig.run(false)
        // the left knee from the side, mid-descent
        repeat(40) { rig.run(false, max = 1); }
        val j = rig.r.body.joints
        val q = rig.ndc(floatArrayOf(j[45].toFloat(), j[46].toFloat(), j[47].toFloat()))
        rig.ctl.doubleTap(q[0], q[1])
        val cam = rig.ctl.camera
        var frames = 0
        var maxOff = 0f
        // a full loop and a half, playing
        repeat((TestMoves.SQUAT.period * 1.5 * 60).toInt()) {
            rig.run(false, max = 1)
            frames++
            val e = FloatArray(3); cam.eye(e)
            assertTrue(e.all { it.isFinite() } && cam.offX.isFinite() && cam.offY.isFinite() && cam.offZ.isFinite())
            val hgt = kotlin.math.sqrt((e[0] - cam.cx) * (e[0] - cam.cx) + (e[2] - cam.cz) * (e[2] - cam.cz))
            assertTrue("eye inside the cylinder at frame $frames", hgt >= cam.radiusXZ + OrbitCamera.CYL_MARGIN - 2e-3f || e[1] >= cam.topY + OrbitCamera.CYL_MARGIN - 2e-3f)
            maxOff = maxOf(maxOff, kotlin.math.abs(cam.offY))
        }
        assertTrue("still following (${cam.followTri})", cam.followTri >= 0)
        assertTrue("the knee's part (segment ${cam.followSeg})", cam.followSeg in listOf(15, 16, 19, 20))
        assertTrue("the target moved with the knee", maxOff > 0.02f)
    }

    /** R1-b: in an inline/full-screen hand-over, only the clock owner writes the shared camera. */
    @Test fun onlyTheClockOwnerAimsTheSharedCamera() {
        val r = HumanRenderer(FakeGles()).also { it.setup(assets("f", 1)); it.setClip(TestMoves.load("squat", "f", 1)); it.pose(0.0) }
        val ctl = ViewerController(TestMoves.SQUAT, reduceMotion = false)
        val inline = Any(); val full = Any()
        ctl.claim(inline)
        assertTrue(ctl.aim(inline, r, 400, 300))
        assertEquals(400f / 300f, ctl.camera.aspect, 1e-6f)
        ctl.claim(full)
        assertTrue(ctl.aim(full, r, 1080, 2000))
        // the old owner is still mid-frame: its camera step is skipped, so the new surface keeps its aspect
        assertFalse(ctl.aim(inline, r, 400, 300))
        assertEquals(1080f / 2000f, ctl.camera.aspect, 1e-6f)
        r.drawAimed(0, 1080, 2000, HumanRenderer.Look.LIGHT)
    }

    @Test fun reduceMotionPicksJumpInOneFrame() {
        val r = HumanRenderer(FakeGles()).also { it.setup(assets("f", 1)); it.setClip(TestMoves.load("squat", "f", 1)) }
        val ctl = ViewerController(TestMoves.SQUAT, reduceMotion = true)
        var t = 1_000_000_000L
        fun tick() { t += 16_666_667L; val d = ctl.frame(t); if (d.pose) r.pose(ctl.time); if (d.draw) r.draw(0, 540, 1080, ctl.camera, HumanRenderer.Look.LIGHT) }
        tick()
        ctl.doubleTap(0f, 0.1f)
        tick()
        // the frame after the pick: the follow point lands (one frame for the jump to the followed point)
        tick()
        assertTrue("picked", ctl.camera.followTri >= 0)
        assertTrue("no glide under Reduce motion", !ctl.camera.moving)
        assertTrue("at the part's zoom (${ctl.camera.zoom})", ctl.camera.zoom == OrbitCamera.PART_ZOOM || ctl.camera.zoom == OrbitCamera.FOCUS_ZOOM)
    }
}
