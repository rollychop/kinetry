package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.content.Muscle
import app.klabs.kinetry.core.human3d.H3dPacks
import app.klabs.kinetry.core.human3d.KMesh
import app.klabs.kinetry.core.human3d.KMuscles
import app.klabs.kinetry.core.human3d.MuscleMap
import app.klabs.kinetry.core.human3d.TestMoves
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.sqrt

/**
 * Tester (M4): a single tap in Muscles mode names the muscle under the finger. Overlapping muscles (a deep one
 * pressed against a superficial one) name the one drawn on top, as the shader's layer push draws it; the side is
 * the body's; the opaque head, hands and feet and the hair hide what is under them; a tap off the body or with
 * the muscles hidden names nothing. Uses the packs (body + muscles).
 */
class MusclePickTest {
    private fun needMuscles() {
        H3dPacks.require()
        val ok = File(H3dPacks.dir, "MUSCLES-READY").exists()
        if (System.getenv("KINETRY_H3D_REQUIRED") == "1") check(ok) { "muscles packs missing" }
        assumeTrue("muscles packs not fetched", ok)
    }

    private fun bytes(name: String): ByteArray = File(H3dPacks.dir, name).readBytes()

    // ---- overlap on the CPU pick itself, with two quads bound rigidly to the real body

    /**
     * Two square patches 4 cm wide in front of the chest, bound rigidly to the root bone: patch A (group 0) at
     * [aOffset] metres in front of patch B (group 1), with source layers [aLayer] / [bLayer] and sides 1 / 2.
     */
    private fun stacked(mesh: KMesh, aOffset: Double, aLayer: Int, bLayer: Int): KMuscles {
        val v = 8
        val pos = DoubleArray(3 * v)
        // the chest, in front of the body (rest pose faces +z)
        val cx = 0.0; val cy = 1.30; val cz = 0.30
        for (q in 0 until 2) for (k in 0 until 4) {
            val i = 4 * q + k
            pos[3 * i] = cx + (if (k % 2 == 0) -0.02 else 0.02)
            pos[3 * i + 1] = cy + (if (k < 2) -0.02 else 0.02)
            pos[3 * i + 2] = cz + (if (q == 0) aOffset else 0.0)
        }
        val joints = IntArray(4 * v)
        val weights = DoubleArray(4 * v) { if (it % 4 == 0) 1.0 else 0.0 }
        val flags = ByteArray(v) { i -> (if (i < 4) (1 or (aLayer shl 4)) else (2 or (bLayer shl 4))).toByte() }
        val group = ByteArray(v) { i -> if (i < 4) 0 else 1 }
        val idx = intArrayOf(0, 1, 2, 1, 3, 2, 4, 5, 6, 5, 7, 6)
        return KMuscles(
            v, pos, FloatArray(3 * v) { if (it % 3 == 2) 1f else 0f }, joints, weights,
            IntArray(3 * v), DoubleArray(3 * v) { 1.0 / 3 }, DoubleArray(v), DoubleArray(v), group, flags, ByteArray(3 * v),
            idx, listOf("pec_upper", "pec_minor"), listOf('m', 'm'), mesh.vertexCount, "0".repeat(64), mesh.bones.size,
        )
    }

    private fun pickStacked(aOffset: Double, aLayer: Int, bLayer: Int): FloatArray? {
        val mesh = H3dPacks.mesh("f", 1)
        val body = PosedBody(mesh, "f")
        body.attachMuscles(stacked(mesh, aOffset, aLayer, bLayer))
        body.musclesOn = true
        body.update(TestMoves.load("squat", "f", 1), 0.0)
        val p = body.muscleVertices
        // the posed patches' centre and normal (rigid: both moved together)
        fun at(i: Int) = floatArrayOf(p[6 * i], p[6 * i + 1], p[6 * i + 2])
        val b0 = at(4); val b1 = at(5); val b2 = at(6)
        val e1 = floatArrayOf(b1[0] - b0[0], b1[1] - b0[1], b1[2] - b0[2]); val e2 = floatArrayOf(b2[0] - b0[0], b2[1] - b0[1], b2[2] - b0[2])
        val n = floatArrayOf(e1[1] * e2[2] - e1[2] * e2[1], e1[2] * e2[0] - e1[0] * e2[2], e1[0] * e2[1] - e1[1] * e2[0])
        val nl = sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]); for (k in 0..2) n[k] /= nl
        // the normal toward patch A (in front)
        val a0 = at(0)
        val s = (a0[0] - b0[0]) * n[0] + (a0[1] - b0[1]) * n[1] + (a0[2] - b0[2]) * n[2]
        if (s < 0 || (s == 0f && n[2] < 0)) for (k in 0..2) n[k] = -n[k]
        val c = FloatArray(3) { k -> (at(4)[k] + at(5)[k] + at(6)[k] + at(7)[k]) / 4 + 0.003f * (if (k == 0) 0.3f else 0f) }
        val o = FloatArray(3) { c[it] + 1.0f * n[it] }
        val d = FloatArray(3) { -n[it] }
        val out = FloatArray(3)
        return if (body.raycastMuscles(o, d, out)) out else null
    }

    @Test fun overlappingMusclesNameTheOneDrawnOnTop() {
        H3dPacks.require()
        // A 1 mm in front but one layer deeper: drawn 3 mm back, behind B, so the tap names B (and its side)
        val behind = pickStacked(0.001, aLayer = 1, bLayer = 0)!!
        assertEquals("deep patch pushed behind", 1f, behind[0])
        assertEquals("its side", 2f, behind[1])
        // A 5 mm in front: still in front after the 3 mm push
        val front = pickStacked(0.005, aLayer = 1, bLayer = 0)!!
        assertEquals(0f, front[0]); assertEquals(1f, front[1])
        // same layer, A 1 mm in front: A
        assertEquals(0f, pickStacked(0.001, 0, 0)!![0])
        // pressed flat (same place, the fit's flattened sheets): the superficial one, whichever is first in the file
        assertEquals(1f, pickStacked(0.0, aLayer = 2, bLayer = 0)!![0])
        assertEquals(0f, pickStacked(0.0, aLayer = 0, bLayer = 2)!![0])
        // the distance reported is the real hit, not the ranked one
        val d = pickStacked(0.001, 1, 0)!![2]
        assertTrue("distance $d", d in 0.99f..1.01f)
    }

    @Test fun nothingAttachedOrMusclesOffNamesNothing() {
        H3dPacks.require()
        val mesh = H3dPacks.mesh("f", 1)
        val body = PosedBody(mesh, "f")
        val out = FloatArray(3)
        body.update(TestMoves.load("squat", "f", 1), 0.0)
        assertFalse(body.raycastMuscles(floatArrayOf(0f, 1.3f, 2f), floatArrayOf(0f, 0f, -1f), out))
        body.attachMuscles(stacked(mesh, 0.001, 0, 0))
        // attached but not posed yet (musclesOn off): the vertices are zeros, nothing to hit
        body.update(TestMoves.load("squat", "f", 1), 0.0)
        assertFalse(body.raycastMuscles(floatArrayOf(0f, 1.3f, 2f), floatArrayOf(0f, 0f, -1f), out))
        body.attachMuscles(null)
        assertFalse(body.raycastMuscles(floatArrayOf(0f, 1.3f, 2f), floatArrayOf(0f, 0f, -1f), out))
    }

    // ---- the renderer's tap (glass skin's opaque parts, hair, off-body), real packs

    private class Rig(sex: String, lod: Int, outer: MusclePickTest) {
        val mu = KMuscles.read(outer.bytes("muscles-$sex/muscles-$sex-lod$lod.kmus"))
        val r = HumanRenderer(FakeGles()).also {
            it.setup(HumanRenderer.Assets(
                H3dPacks.mesh(sex, lod), sex, Ktx1.read(outer.bytes("body-$sex/albedo.ktx")), StudioProbe.read(outer.bytes("studio-probe.kprb")),
                skinMask = Ktx1.read(outer.bytes("body-$sex/skinmask.ktx")), skinSrgb = intArrayOf(196, 148, 120),
                parts = listOf(
                    HumanRenderer.Part(HumanRenderer.Part.Kind.HAIR, KMesh.read(outer.bytes("body-$sex/body-$sex-hair.kmesh")), Ktx1.read(outer.bytes("body-$sex/hair.ktx"))),
                    HumanRenderer.Part(HumanRenderer.Part.Kind.EYES, KMesh.read(outer.bytes("body-$sex/body-$sex-eyes.kmesh")), Ktx1.read(outer.bytes("body-$sex/eyes.ktx"))),
                ),
            ))
            it.setClip(TestMoves.load("squat", sex, lod))
            it.setMuscles(mu)
            val lv = FloatArray(mu.groups.size)
            MuscleMap.levelsFor(mu.groups, listOf(Muscle.QUADS, Muscle.GLUTES), listOf(Muscle.HAMSTRINGS), lv)
            it.setHighlight(lv)
            it.showMuscles = true
        }
        val partsOf = listOf(
            HumanRenderer.Part(HumanRenderer.Part.Kind.HAIR, KMesh.read(outer.bytes("body-$sex/body-$sex-hair.kmesh")), Ktx1.read(outer.bytes("body-$sex/hair.ktx"))),
            HumanRenderer.Part(HumanRenderer.Part.Kind.EYES, KMesh.read(outer.bytes("body-$sex/body-$sex-eyes.kmesh")), Ktx1.read(outer.bytes("body-$sex/eyes.ktx"))),
        )
        val ctl = ViewerController(TestMoves.SQUAT, reduceMotion = true)
        var t = 1_000_000_000L
        var named: Pair<Int, Int>? = null
        var calls = 0

        init {
            ctl.camera.onNamed = { g, s -> named = g to s; calls++ }
            ctl.setPlaying(false)
            run()
        }

        fun run(max: Int = 120) {
            var n = 0
            do {
                t += 16_666_667L
                val d = ctl.frame(t)
                // as GlRenderThread: a renderer whose pose was dropped (Muscles on/off) poses before it draws
                if (d.pose || (d.draw && !r.posed)) r.pose(ctl.time)
                if (d.draw) r.draw(0, 540, 1080, ctl.camera, HumanRenderer.Look.LIGHT)
                n++
            } while ((ctl.camera.moving || ctl.camera.namePending) && n < max)
        }

        fun ndc(p: FloatArray): FloatArray {
            val vp = FloatArray(16); val e = FloatArray(3); val q = FloatArray(4)
            ctl.camera.viewProj(vp, 0, e)
            Mat4.transform(vp, 0, p[0], p[1], p[2], q)
            return floatArrayOf(q[0] / q[3], q[1] / q[3])
        }

        fun joint(j: Int) = r.body.joints.let { floatArrayOf(it[3 * j].toFloat(), it[3 * j + 1].toFloat(), it[3 * j + 2].toFloat()) }

        fun tap(p: FloatArray): Pair<Int, Int>? {
            named = null
            val q = ndc(p)
            ctl.tapName(q[0], q[1])
            run()
            return named
        }

        /** A hair point (as drawn) whose line of sight from the camera meets a muscle 1 cm or more behind it, no skin first. */
        fun hairOverAMuscle(): FloatArray? {
            val vp = FloatArray(16); val eye = FloatArray(3)
            ctl.camera.viewProj(vp, 0, eye)
            val m = FloatArray(16)
            r.body.partMatrix(1, m, 0)
            val hair = r.body.parts[1]
            val sag = FloatArray(4); HairSag.axisAngle(m, 0, sag)
            val c = FloatArray(3); HumanRenderer.headCenter(partsOf, c)
            val b = FloatArray(3); val q = FloatArray(4); val d = FloatArray(3); val out = FloatArray(4)
            var best: FloatArray? = null; var gap = 0.01f
            for (i in 0 until hair.vertexCount step 3) {
                HairSag.bend(hair.positions[3 * i].toFloat(), hair.positions[3 * i + 1].toFloat(), hair.positions[3 * i + 2].toFloat(), c, sag, b, 0)
                Mat4.transform(m, 0, b[0], b[1], b[2], q)
                for (k in 0 until 3) d[k] = q[k] - eye[k]
                val len = kotlin.math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
                for (k in 0 until 3) d[k] /= len
                if (r.body.raycast(eye, d, out) && out[3] < len + 0.005f) continue
                if (!r.body.raycastMuscles(eye, d, out)) continue
                if (out[2] - len > gap) { gap = out[2] - len; best = floatArrayOf(q[0], q[1], q[2]) }
            }
            return best
        }

        /** The hair's point nearest [eye] as drawn (bent by gravity like the hair vertex shader). */
        fun hairNearest(eye: FloatArray): FloatArray {
            val m = FloatArray(16)
            r.body.partMatrix(1, m, 0)
            val hair = r.body.parts[1]
            val sag = FloatArray(4); HairSag.axisAngle(m, 0, sag)
            val c = FloatArray(3); HumanRenderer.headCenter(partsOf, c)
            val b = FloatArray(3); val q = FloatArray(4); val out = FloatArray(3)
            var best = Float.MAX_VALUE
            for (i in 0 until hair.vertexCount) {
                HairSag.bend(hair.positions[3 * i].toFloat(), hair.positions[3 * i + 1].toFloat(), hair.positions[3 * i + 2].toFloat(), c, sag, b, 0)
                Mat4.transform(m, 0, b[0], b[1], b[2], q)
                val d = (q[0] - eye[0]) * (q[0] - eye[0]) + (q[1] - eye[1]) * (q[1] - eye[1]) + (q[2] - eye[2]) * (q[2] - eye[2])
                if (d < best) { best = d; out[0] = q[0]; out[1] = q[1]; out[2] = q[2] }
            }
            return out
        }

        /** The hair's extreme point toward (dx, dy, dz) as drawn: bent by gravity like the hair vertex shader (HairSag). */
        fun hairExtreme(dx: Float, dy: Float, dz: Float): FloatArray {
            val m = FloatArray(16)
            r.body.partMatrix(1, m, 0)
            val hair = r.body.parts[1]
            val sag = FloatArray(4); HairSag.axisAngle(m, 0, sag)
            val c = FloatArray(3); HumanRenderer.headCenter(partsOf, c)
            val b = FloatArray(3)
            var best = -Float.MAX_VALUE; val out = FloatArray(3); val q = FloatArray(4)
            for (i in 0 until hair.vertexCount) {
                HairSag.bend(hair.positions[3 * i].toFloat(), hair.positions[3 * i + 1].toFloat(), hair.positions[3 * i + 2].toFloat(), c, sag, b, 0)
                Mat4.transform(m, 0, b[0], b[1], b[2], q)
                val s = q[0] * dx + q[1] * dy + q[2] * dz
                if (s > best) { best = s; out[0] = q[0]; out[1] = q[1]; out[2] = q[2] }
            }
            return out
        }
    }

    private fun mid(a: FloatArray, b: FloatArray, t: Float = 0.5f) = FloatArray(3) { a[it] + t * (b[it] - a[it]) }

    @Test fun aTapOnEachThighNamesAThighMuscleOnTheBodysOwnSide() {
        needMuscles()
        for (sx in listOf("f", "m")) for (lod in 0..1) {
            val rig = Rig(sx, lod, this)
            rig.ctl.preset(OrbitCamera.Preset.FRONT); rig.run()
            val thigh = setOf("rectus_femoris", "vastus_lateralis", "vastus_medialis", "vastus_intermedius", "sartorius", "adductor_longus", "adductor_magnus", "gracilis", "tensor_fasciae_latae", "biceps_femoris",
                // the greater trochanter is under the skin at the side of the hip (the low tier's male thigh names it there)
                "femur")
            for ((hip, knee, side) in listOf(Triple(J_HIP_L, J_KNEE_L, 1), Triple(J_HIP_L + 4, J_KNEE_L + 4, 2))) {
                val n = rig.tap(mid(rig.joint(hip), rig.joint(knee), 0.45f))
                assertTrue("$sx LOD$lod: tap on the thigh named nothing", n != null && n.first >= 0)
                val g = rig.mu.groups[n!!.first]
                assertTrue("$sx LOD$lod side $side: named $g", g in thigh)
                assertEquals("$sx LOD$lod $g: side", side, n.second)
            }
        }
    }

    @Test fun aTapOffTheBodyNamesNothingAndATapWithMusclesHiddenIsIgnored() {
        needMuscles()
        val rig = Rig("f", 1, this)
        rig.ctl.tapName(0.97f, 0.97f); rig.named = null; rig.run()
        assertEquals(-1 to 0, rig.named)
        rig.r.showMuscles = false
        val calls = rig.calls
        rig.tap(mid(rig.joint(J_HIP_L), rig.joint(J_KNEE_L)))
        assertEquals("no answer while the muscles are hidden", calls, rig.calls)
    }

    @Test fun aTapOnAnOpaqueHandOrTheFaceNamesNothing() {
        needMuscles()
        for (sx in listOf("f", "m")) {
            val rig = Rig(sx, 0, this)
            rig.ctl.preset(OrbitCamera.Preset.FRONT); rig.run()
            // the face: a little in front of the head joint, at eye height
            val head = rig.joint(J_HEAD)
            val face = rig.tap(floatArrayOf(head[0], head[1] + 0.05f, head[2] + 0.06f))
            assertTrue("$sx face named ${face?.let { rig.mu.groups.getOrNull(it.first) }}", face == null || face.first < 0)
            // the back of the hand from the side (the hand hangs by the thigh in the squat's first frame)
            rig.ctl.preset(OrbitCamera.Preset.SIDE); rig.run()
            val w = rig.joint(J_WRIST_L); val e = rig.joint(J_ELBOW_L)
            val hand = rig.tap(FloatArray(3) { w[it] + 0.5f * (w[it] - e[it]) * 0.25f })
            assertTrue("$sx hand named ${hand?.let { rig.mu.groups.getOrNull(it.first) }}", hand == null || hand.first < 0)
        }
    }

    /**
     * The ponytail hangs over the upper back. Seen from behind it is drawn over the trapezius, but the tap test
     * only knows the skin's opaque parts (head, hands, feet), not the hair: a tap on the hair names the muscle
     * behind it.
     */
    @Test fun aTapOnTheHairNamesNothing() {
        needMuscles()
        var tried = 0
        for (preset in listOf(OrbitCamera.Preset.BACK, OrbitCamera.Preset.THREE_QUARTER, OrbitCamera.Preset.SIDE)) {
            val rig = Rig("f", 0, this)
            rig.ctl.preset(preset); rig.run()
            // a hair point (as drawn, bent by gravity) with a muscle behind it on the same line of sight and no skin in
            // front of it: the tap must name nothing (before the fix it named the muscle behind the hair)
            val p = rig.hairOverAMuscle() ?: continue
            tried++
            val n = rig.tap(p)
            assertTrue("$preset: hair tap named ${n?.let { rig.mu.groups.getOrNull(it.first) }}", n != null && n.first < 0)
        }
        assertTrue("found a hair point over a muscle", tried > 0)
    }
}

// logical joints (Pose3d order, KMesh.LOGICAL)
private const val J_HEAD = 5
private const val J_ELBOW_L = 8
private const val J_WRIST_L = 9
private const val J_HIP_L = 14
private const val J_KNEE_L = 15
