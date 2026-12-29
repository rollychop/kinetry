package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.human3d.H3dPacks
import app.klabs.kinetry.core.human3d.SquatClips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.lang.management.ManagementFactory
import kotlin.math.abs
import kotlin.math.sqrt

/** The renderer's pack-backed parts: textures, the CPU-posed body, and the renderer driven through [FakeGles]. */
class Render3dTest {
    private fun bytes(name: String): ByteArray { H3dPacks.require(); return File(H3dPacks.dir, name).readBytes() }

    @Test fun albedoKtxHasTheFullEtc2MipChain() {
        val k = Ktx1.read(bytes("body-f/albedo.ktx"))
        assertEquals(1024, k.width); assertEquals(1024, k.height)
        assertEquals(11, k.levels.size)
        for ((i, lv) in k.levels.withIndex()) assertEquals(Ktx1.etc2Bytes(1024 shr i, 1024 shr i), lv.remaining())
        assertTrue(k.levels.all { it.isDirect })
    }

    @Test fun cutOrBentKtxFailsAsAFormatError() {
        val good = bytes("body-f/albedo.ktx")
        for (cut in listOf(10, 63, 64, 70, 1000, good.size / 2, good.size - 1)) expectFormatError { Ktx1.read(good.copyOf(cut)) }
        // levels field off by one, wrong format, a big-endian marker
        for ((at, v) in listOf(56 to 10, 28 to 0x8D64, 12 to 0x01020304)) {
            val b = good.copyOf()
            java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(at, v)
            expectFormatError { Ktx1.read(b) }
        }
        expectFormatError { Ktx1.read(good + byteArrayOf(0, 0, 0, 0)) }
    }

    @Test fun probeReadsItsShAndEveryCubeLevel() {
        val p = StudioProbe.read(bytes("studio-probe.kprb"))
        assertEquals(32, p.faceSize); assertEquals(6, p.levelCount)
        assertEquals(27, p.sh.size)
        // mean irradiance is pi: the constant band gives about 1 for a white surface
        assertEquals(1.0, p.sh[0] * 0.282095, 0.35)
        for (lv in 0 until 6) for (f in 0 until 6) assertEquals((32 shr lv) * (32 shr lv) * 4, p.faces[lv][f].remaining())
        val good = bytes("studio-probe.kprb")
        for (cut in listOf(3, 31, 200, good.size - 1)) expectFormatError { StudioProbe.read(good.copyOf(cut)) }
        expectFormatError { StudioProbe.read(good.copyOf().also { it[0] = 'X'.code.toByte() }) }
    }

    @Test fun posedBodyIsTheReferenceDeformationWithUnitNormals() {
        val body = PosedBody(H3dPacks.mesh("f"), "f")
        assertTrue("GNM triangles face outward counter-clockwise", body.ccw)
        val clip = SquatClips.BODYWEIGHT
        for (t in doubleArrayOf(0.0, 1.0, 2.1, 3.3)) {
            body.update(clip, t)
            val p = body.deformer.positions
            var worst = 0.0
            for (i in 0 until body.mesh.vertexCount) {
                for (k in 0 until 3) worst = maxOf(worst, abs(body.vertices[6 * i + k] - p[3 * i + k]))
                val nx = body.vertices[6 * i + 3]; val ny = body.vertices[6 * i + 4]; val nz = body.vertices[6 * i + 5]
                assertEquals(1.0, sqrt((nx * nx + ny * ny + nz * nz).toDouble()), 1e-3)
            }
            assertTrue("float upload vs double runtime $worst m", worst < 1e-6)
        }
    }

    @Test fun restNormalsMatchThePackAndSeamTwinsShadeAlike() {
        val mesh = H3dPacks.mesh("f")
        val body = PosedBody(mesh, "f")
        // the rest pose: geometric + detail = the pack's own normal (the contact step may move a few skin points)
        body.update(app.klabs.kinetry.core.human3d.Pose3d())
        var bad = 0
        for (i in 0 until mesh.vertexCount) {
            val d = body.vertices[6 * i + 3] * mesh.normals[3 * i] + body.vertices[6 * i + 4] * mesh.normals[3 * i + 1] + body.vertices[6 * i + 5] * mesh.normals[3 * i + 2]
            if (d < 0.99f) bad++
        }
        assertTrue("$bad of ${mesh.vertexCount} rest normals off the pack's", bad < mesh.vertexCount / 200)
        // vertices split on UV seams (same rest position) get the same geometric part, so the seam can't show
        val byPos = HashMap<Triple<Double, Double, Double>, Int>()
        var pairs = 0
        for (i in 0 until mesh.vertexCount) {
            val key = Triple(mesh.positions[3 * i], mesh.positions[3 * i + 1], mesh.positions[3 * i + 2])
            val j = byPos.putIfAbsent(key, i) ?: continue
            pairs++
            val dn = mesh.normals[3 * i] * mesh.normals[3 * j] + mesh.normals[3 * i + 1] * mesh.normals[3 * j + 1] + mesh.normals[3 * i + 2] * mesh.normals[3 * j + 2]
            if (dn < 0.999f) continue // a hard edge in the pack's own normals: leave it
            val d = body.vertices[6 * i + 3] * body.vertices[6 * j + 3] + body.vertices[6 * i + 4] * body.vertices[6 * j + 4] + body.vertices[6 * i + 5] * body.vertices[6 * j + 5]
            assertTrue("seam twins $i/$j shade apart ($d)", d > 0.995f)
        }
        assertTrue("the mesh has UV seams", pairs > 50)
    }

    @Test fun clipBoundsHoldEveryVertexOfEveryFrame() {
        val body = PosedBody(H3dPacks.mesh("m"), "m")
        for (clip in SquatClips.ALL) {
            val s = FloatArray(7)
            body.clipBounds(clip, 24, s)
            assertTrue(s[3] in 0.8f..1.3f)
            assertTrue("the cylinder sits on the floor", s[4] in -0.01f..0.02f)
            assertTrue(s[6] <= s[3])
            for (k in 0 until 40) {
                body.update(clip, clip.period * k / 40.0 + 0.013)
                for (i in 0 until body.mesh.vertexCount) {
                    val dx = body.vertices[6 * i] - s[0]; val dy = body.vertices[6 * i + 1] - s[1]; val dz = body.vertices[6 * i + 2] - s[2]
                    // sampled 24 times, checked at 40 others: 3 cm of slack between samples
                    assertTrue("${clip.id} vertex $i outside the fit", sqrt(dx * dx + dy * dy + dz * dz) <= s[3] + 0.03f)
                    assertTrue("${clip.id} vertex $i outside the cylinder", sqrt(dx * dx + dz * dz) <= s[6] + 0.03f && body.vertices[6 * i + 1] <= s[5] + 0.03f)
                }
            }
        }
    }

    private fun renderer(gl: FakeGles, sex: String = "f"): HumanRenderer {
        val r = HumanRenderer(gl)
        r.setup(HumanRenderer.Assets(H3dPacks.mesh(sex), sex, Ktx1.read(bytes("body-$sex/albedo.ktx")), StudioProbe.read(bytes("studio-probe.kprb"))))
        return r
    }

    @Test fun rendererDrawsBackdropFloorBodyAndShadowPasses() {
        val gl = FakeGles()
        val r = renderer(gl)
        r.setClip(SquatClips.BODYWEIGHT)
        try { r.draw(0, 800, 600, OrbitCamera(), HumanRenderer.Look.LIGHT); fail("draw before pose") } catch (_: RenderException) {}
        gl.draws = 0
        r.pose(0.0)
        // shadow mask + 4 blur passes
        assertEquals(5, gl.draws)
        val up = gl.uploadedBytes
        r.draw(0, 800, 600, OrbitCamera(), HumanRenderer.Look.LIGHT)
        assertEquals(8, gl.draws)
        assertEquals("a camera-only frame uploads nothing", up, gl.uploadedBytes)
        r.checkError("ok")
        gl.pendingError = 0x0505
        try { r.checkError("x"); fail("a GL error must surface") } catch (e: RenderException) { assertTrue(e.message!!.contains("0x505")) }
        r.release()
        assertTrue(gl.deleted >= 16)
    }

    @Test fun aShaderThatDoesNotCompileIsARenderExceptionWithItsLog() {
        val gl = FakeGles().apply { failCompile = { it.contains("uContact") } }
        try { renderer(gl); fail() } catch (e: RenderException) { assertTrue(e.message!!, e.message!!.contains("floor fragment shader: 0:1: fake compile error")) }
    }

    @Test fun animatedFramesAllocateNothing() {
        val gl = FakeGles()
        val r = renderer(gl)
        r.setClip(SquatClips.GOBLET)
        val cam = OrbitCamera()
        val ctl = ViewerController(SquatClips.GOBLET, reduceMotion = false)
        var t = 1_000_000_000L
        repeat(200) { val d = ctl.frame(t); if (d.pose) r.pose(ctl.time); r.draw(0, 640, 480, cam, HumanRenderer.Look.LIGHT); t += 16_666_667L }
        val mx = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val id = Thread.currentThread().id
        val before = mx.getThreadAllocatedBytes(id)
        repeat(300) {
            val d = ctl.frame(t)
            if (d.pose) r.pose(ctl.time)
            if (d.draw) r.draw(0, 640, 480, cam, HumanRenderer.Look.LIGHT)
            t += 16_666_667L
        }
        val bytes = mx.getThreadAllocatedBytes(id) - before
        assertTrue("$bytes B over 300 frames", bytes < 1024)
        println("render3d: $bytes B allocated over 300 animated frames")
    }

    @Test fun shadersAreGlslEs300AndDeclareWhatTheRendererSets() {
        for (s in listOf(Shaders.BODY_VS, Shaders.BODY_FS, Shaders.FLOOR_VS, Shaders.FLOOR_FS, Shaders.SHADOW_VS, Shaders.SHADOW_FS, Shaders.BLUR_FS, Shaders.BACKDROP_VS, Shaders.BACKDROP_FS)) {
            assertTrue(s.startsWith("#version 300 es\n"))
            assertFalse("no discard (R10: alpha-to-coverage only)", s.contains("discard"))
        }
        for (u in listOf("uViewProj", "uEye", "uSh", "uTone", "uExposure", "uEnvMaxLod", "uAlbedo", "uEnv")) assertTrue(u, (Shaders.BODY_VS + Shaders.BODY_FS).contains(u))
        assertTrue("every program writes sRGB itself or is a mask", Shaders.BODY_FS.contains("toSrgb("))
    }

    private fun expectFormatError(block: () -> Unit) {
        try { block(); fail("expected a format error") } catch (_: TextureFormatException) {}
    }
}
