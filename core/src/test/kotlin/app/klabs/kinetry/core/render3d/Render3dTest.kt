package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.human3d.H3dPacks
import app.klabs.kinetry.core.human3d.KMesh
import app.klabs.kinetry.core.human3d.TestMoves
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
        val clip = TestMoves.SQUAT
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
        for (clip in listOf("squat", "squat_goblet", "squat_sumo", "chair_pose").map { TestMoves.load(it, "m") }) {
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

    /** A body's full v2 assets, as the app loads them: LOD, albedo, skin mask + colour, eyes and hair. */
    private fun assets(sex: String, lod: Int = 0, normal: Boolean = false): HumanRenderer.Assets {
        val skin = when (sex) { "f" -> intArrayOf(196, 148, 120); else -> intArrayOf(182, 134, 106) }
        return HumanRenderer.Assets(
            H3dPacks.mesh(sex, lod), sex, Ktx1.read(bytes("body-$sex/albedo.ktx")), StudioProbe.read(bytes("studio-probe.kprb")),
            skinMask = Ktx1.read(bytes("body-$sex/skinmask.ktx")), skinSrgb = skin,
            parts = listOf(
                HumanRenderer.Part(HumanRenderer.Part.Kind.HAIR, KMesh.read(bytes("body-$sex/body-$sex-hair.kmesh")), Ktx1.read(bytes("body-$sex/hair.ktx"))),
                HumanRenderer.Part(HumanRenderer.Part.Kind.EYES, KMesh.read(bytes("body-$sex/body-$sex-eyes.kmesh")), Ktx1.read(bytes("body-$sex/eyes.ktx"))),
            ),
            normalMap = if (normal) Ktx1.read(bytes("body-$sex/normal.ktx")) else null,
            prop = KProp.read(app.klabs.kinetry.core.human3d.TestMoves.propFile().readBytes()),
        )
    }

    private fun renderer(gl: FakeGles, sex: String = "f", normal: Boolean = false): HumanRenderer {
        val r = HumanRenderer(gl)
        r.setup(assets(sex, normal = normal))
        return r
    }

    @Test fun v2MapsReadInTheirOwnFormats() {
        for (sex in listOf("f", "m")) {
            val mask = Ktx1.read(bytes("body-$sex/skinmask.ktx"))
            assertEquals(GL.COMPRESSED_R11_EAC, mask.internalFormat); assertEquals("the mask stays linear", GL.COMPRESSED_R11_EAC, mask.srgbFormat)
            // 512 up to human3d-v4, the albedo's 1024 from v5: a full mip chain either way
            assertTrue("mask ${mask.width}", mask.width == 512 || mask.width == 1024)
            assertEquals(Integer.numberOfTrailingZeros(mask.width) + 1, mask.levels.size)
            val hair = Ktx1.read(bytes("body-$sex/hair.ktx"))
            assertTrue(hair.hasAlpha); assertEquals(GL.COMPRESSED_SRGB8_ALPHA8_ETC2_EAC, hair.srgbFormat)
            assertEquals(Ktx1.levelBytes(GL.COMPRESSED_RGBA8_ETC2_EAC, 512, 512), hair.levels[0].remaining())
            assertEquals(512 * 512, hair.levels[0].remaining())
            val eyes = Ktx1.read(bytes("body-$sex/eyes.ktx"))
            assertFalse(eyes.hasAlpha); assertEquals(GL.COMPRESSED_SRGB8_ETC2, eyes.srgbFormat)
            assertEquals(GL.COMPRESSED_SRGB8_ETC2, Ktx1.read(bytes("body-$sex/albedo.ktx")).srgbFormat)
        }
    }

    @Test fun partsRideTheHeadRigidlyAndCountInTheFraming() {
        for (sex in listOf("f", "m")) {
            val a = assets(sex)
            val parts = a.parts.sortedBy { it.kind.ordinal }
            val body = PosedBody(a.mesh, sex, parts.map { it.mesh })
            assertEquals(2, body.partBone.size)
            assertTrue(body.partBone.all { a.mesh.bones[it].name == "head" })
            val eyes = a.parts.first { it.kind == HumanRenderer.Part.Kind.EYES }.mesh
            val hair = a.parts.first { it.kind == HumanRenderer.Part.Kind.HAIR }.mesh
            assertTrue("eyes are closed shapes facing out", PosedBody.signedVolume(eyes) > 0)
            val m = FloatArray(16)
            val clip = TestMoves.SQUAT
            val s = FloatArray(7)
            body.clipBounds(clip, 24, s)
            val restHead = run { body.update(app.klabs.kinetry.core.human3d.Pose3d()); body.joints.copyOfRange(15, 18) }
            for (t in doubleArrayOf(0.0, 0.8, ViewerController.bottomTime(clip))) {
                body.update(clip, t)
                val head = body.joints.copyOfRange(15, 18)
                val eyeIdx = 0
                body.partMatrix(eyeIdx, m, 0)
                // a rigid move: every eye vertex keeps its distance to the head joint
                for (i in 0 until eyes.vertexCount step 7) {
                    val q = FloatArray(4)
                    Mat4.transform(m, 0, eyes.positions[3 * i].toFloat(), eyes.positions[3 * i + 1].toFloat(), eyes.positions[3 * i + 2].toFloat(), q)
                    val d0 = dist(eyes.positions[3 * i], eyes.positions[3 * i + 1], eyes.positions[3 * i + 2], restHead)
                    val d1 = dist(q[0].toDouble(), q[1].toDouble(), q[2].toDouble(), head)
                    assertEquals(d0, d1, 1e-4)
                    assertTrue("eye inside the head's reach", d1 < 0.15)
                }
                // the hair stays inside the framing sphere and cylinder
                val hm = FloatArray(16); body.partMatrix(1 - eyeIdx, hm, 0)
                val q = FloatArray(4)
                for (i in 0 until hair.vertexCount) {
                    Mat4.transform(hm, 0, hair.positions[3 * i].toFloat(), hair.positions[3 * i + 1].toFloat(), hair.positions[3 * i + 2].toFloat(), q)
                    val dx = q[0] - s[0]; val dy = q[1] - s[1]; val dz = q[2] - s[2]
                    assertTrue("hair vertex $i outside the fit", sqrt(dx * dx + dy * dy + dz * dz) <= s[3] + 0.03f)
                    assertTrue("hair vertex $i above the cylinder", q[1] <= s[5] + 0.03f)
                }
            }
        }
    }

    private fun dist(x: Double, y: Double, z: Double, j: DoubleArray): Double =
        sqrt((x - j[0]) * (x - j[0]) + (y - j[1]) * (y - j[1]) + (z - j[2]) * (z - j[2]))

    @Test fun aPartOffTheBodysSkeletonOrNotRigidIsRefused() {
        val a = assets("f")
        val hair = a.parts.first { it.kind == HumanRenderer.Part.Kind.HAIR }.mesh
        val bent = KMesh(hair.vertexCount, hair.positions, hair.normals, hair.uvs, hair.joints.copyOf().also { it[0] = 0 }, hair.weights,
            hair.indices, hair.segments, hair.contactWeight, hair.bones, hair.logical, hair.contact, hair.correctives, hair.boundsMin, hair.boundsMax, hair.version)
        try { PosedBody(a.mesh, "f", listOf(bent)); fail() } catch (e: RenderException) { assertTrue(e.message!!.contains("rigid")) }
    }

    @Test fun everyToneGivesTheSameSkinOnEitherBody() {
        // the tone uniform is target / the pack's own skin: so target = uTone x skin colour, the same for f and m
        for (tone in 0 until 4) {
            val want = FloatArray(3) { HumanRenderer.SKIN_BASE_LIN[it] * HumanRenderer.SKIN_TONES[tone][it] }
            for ((sex, srgb) in listOf("f" to intArrayOf(196, 148, 120), "m" to intArrayOf(182, 134, 106))) {
                val gl = FakeGles()
                val r = renderer(gl, sex)
                r.setTone(tone)
                r.setClip(TestMoves.SQUAT); r.pose(0.0)
                r.draw(0, 320, 240, OrbitCamera(), HumanRenderer.Look.LIGHT)
                val t = gl.uniform3["uTone".length]!!
                for (k in 0 until 3) assertEquals("$sex tone $tone ch $k", want[k], t[k] * HumanRenderer.srgbToLinear(srgb[k] / 255f), 1e-4f)
            }
        }
    }

    @Test fun rendererDrawsBackdropFloorBodyAndShadowPasses() {
        val gl = FakeGles()
        val r = renderer(gl)
        r.setClip(TestMoves.SQUAT)
        try { r.draw(0, 800, 600, OrbitCamera(), HumanRenderer.Look.LIGHT); fail("draw before pose") } catch (_: RenderException) {}
        gl.draws = 0
        r.pose(0.0)
        // shadow mask (body + hair) + 4 blur passes
        assertEquals(6, gl.draws)
        val up = gl.uploadedBytes
        r.draw(0, 800, 600, OrbitCamera(), HumanRenderer.Look.LIGHT)
        // backdrop, floor, body, eyes, hair
        assertEquals(11, gl.draws)
        assertTrue("hair under MSAA: alpha-to-coverage on for its draw only", gl.a2cDraws == 1 && !gl.a2cOn)
        assertEquals("a camera-only frame uploads nothing", up, gl.uploadedBytes)
        r.checkError("ok")
        gl.pendingError = 0x0505
        try { r.checkError("x"); fail("a GL error must surface") } catch (e: RenderException) { assertTrue(e.message!!.contains("0x505")) }
        r.release()
        assertTrue(gl.deleted >= 30)
    }

    @Test fun withoutMsaaTheHairIsCutNotCovered() {
        val gl = FakeGles().apply { samples = 0 }
        val r = renderer(gl)
        r.setClip(TestMoves.SQUAT); r.pose(0.0)
        r.draw(0, 320, 240, OrbitCamera(), HumanRenderer.Look.LIGHT)
        assertEquals(0, gl.a2cDraws)
        assertTrue(gl.programSources(gl.lastDrawProgram).contains("discard"))
    }

    @Test fun aShaderThatDoesNotCompileIsARenderExceptionWithItsLog() {
        val gl = FakeGles().apply { failCompile = { it.contains("uContact") } }
        try { renderer(gl); fail() } catch (e: RenderException) { assertTrue(e.message!!, e.message!!.contains("floor fragment shader: 0:1: fake compile error")) }
    }

    @Test fun animatedFramesAllocateNothing() {
        val gl = FakeGles()
        val r = renderer(gl)
        r.setClip(TestMoves.load("squat_goblet"))
        val ctl = ViewerController(TestMoves.load("squat_goblet"), reduceMotion = false)
        var t = 1_000_000_000L
        // measured while the camera follows a part (a double-tap on the body, then the squat plays)
        ctl.doubleTap(0f, 0.2f)
        repeat(1000) { val d = ctl.frame(t); if (d.pose) r.pose(ctl.time); r.draw(0, 640, 480, ctl.camera, HumanRenderer.Look.LIGHT); t += 16_666_667L }
        val mx = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val id = Thread.currentThread().id
        val before = mx.getThreadAllocatedBytes(id)
        repeat(300) {
            val d = ctl.frame(t)
            if (d.pose) r.pose(ctl.time)
            if (d.draw) r.draw(0, 640, 480, ctl.camera, HumanRenderer.Look.LIGHT)
            t += 16_666_667L
        }
        val bytes = mx.getThreadAllocatedBytes(id) - before
        assertTrue("the camera follows a part", ctl.camera.followTri >= 0)
        assertTrue("$bytes B over 300 frames", bytes < 1024)
        println("render3d: $bytes B allocated over 300 animated frames")
    }

    @Test fun shadersAreGlslEs300AndDeclareWhatTheRendererSets() {
        for (s in listOf(Shaders.BODY_VS, Shaders.BODY_FS, Shaders.EYE_FS, Shaders.HAIR_FS, Shaders.FLOOR_VS, Shaders.FLOOR_FS, Shaders.SHADOW_VS, Shaders.SHADOW_FS, Shaders.BLUR_FS, Shaders.BACKDROP_VS, Shaders.BACKDROP_FS)) {
            assertTrue(s.startsWith("#version 300 es\n"))
            assertFalse("no discard (R10: alpha-to-coverage only)", s.contains("discard"))
        }
        assertTrue("only the no-MSAA hair cuts", Shaders.HAIR_CUT_FS.contains("discard"))
        for (u in listOf("uViewProj", "uModel", "uEye", "uSh", "uTone", "uMask", "uMat", "uExposure", "uEnvMaxLod", "uAlbedo", "uEnv")) assertTrue(u, (Shaders.BODY_VS + Shaders.BODY_FS).contains(u))
        assertFalse("the skin is found by the mask, not by colour", Shaders.BODY_FS.contains("s.r - s.b"))
        assertTrue(Shaders.HAIR_FS.contains("#define HAIR 1") && Shaders.HAIR_FS.contains("uTexSize"))
        assertTrue("every program writes sRGB itself or is a mask", Shaders.BODY_FS.contains("toSrgb("))
    }

    @Test fun theNormalMapIsLinearEtc2AndOnlyTheHighTierDrawsIt() {
        for (sex in listOf("f", "m")) {
            val n = Ktx1.read(bytes("body-$sex/normal.ktx"))
            assertEquals(GL.COMPRESSED_RGB8_ETC2, n.internalFormat)
            assertEquals(1024, n.width); assertEquals(11, n.levels.size)
        }
        val gl = FakeGles()
        val r = renderer(gl, normal = true)
        r.setClip(TestMoves.SQUAT); r.pose(0.0)
        r.draw(0, 320, 240, OrbitCamera(), HumanRenderer.Look.LIGHT)
        val bodyProgram = gl.programs.first { gl.programSources(it).contains("#define SKIN 1") }
        assertTrue("the skin samples the map", gl.programSources(bodyProgram).contains("#define NORMAL_MAP 1"))
        assertTrue("uploaded linear, never as sRGB", GL.COMPRESSED_RGB8_ETC2 in gl.compressedFormats && GL.COMPRESSED_SRGB8_ETC2 in gl.compressedFormats)
        // without a map (the low tier, or a v2 pack) the skin program has no map at all
        val plain = FakeGles()
        renderer(plain).also { it.setClip(TestMoves.SQUAT); it.pose(0.0); it.draw(0, 320, 240, OrbitCamera(), HumanRenderer.Look.LIGHT) }
        assertFalse(plain.programs.any { plain.programSources(it).contains("#define NORMAL_MAP") })
        assertTrue(Shaders.BODY_NORMAL_FS.contains("#define NORMAL_MAP 1") && !Shaders.BODY_FS.contains("#define NORMAL_MAP"))
        assertFalse("no discard", Shaders.BODY_NORMAL_FS.contains("discard"))
    }

    @Test fun hairCardsLightRoundTheHeadsCentre() {
        for (sex in listOf("f", "m")) {
            val a = assets(sex)
            val c = FloatArray(3)
            HumanRenderer.headCenter(a.parts, c)
            val hair = a.parts.first { it.kind == HumanRenderer.Part.Kind.HAIR }.mesh
            var near = 0
            for (i in 0 until hair.vertexCount) {
                val dx = hair.positions[3 * i] - c[0]; val dy = hair.positions[3 * i + 1] - c[1]; val dz = hair.positions[3 * i + 2] - c[2]
                if (sqrt(dx * dx + dy * dy + dz * dz) in 0.05..0.16) near++
            }
            // most cards sit on the scalp, 5-16 cm out from the centre (the ponytail's tail hangs further)
            assertTrue("$sex: $near of ${hair.vertexCount} hair vertices round the centre", near > hair.vertexCount * 0.6)
        }
        assertTrue(Shaders.HAIR_VS.contains("vRadial") && Shaders.HAIR_FS.contains("HAIR_ROUND"))
        assertFalse("the body keeps its own vertex shader", Shaders.BODY_VS.contains("#define HAIR"))
        assertTrue(Shaders.HAIR_VS.contains("#define HAIR 1"))
        assertTrue(HumanRenderer.HAIR_SPECULAR <= 0.25f && HumanRenderer.HAIR_ROUGHNESS >= 0.75f)
    }

    @Test fun aDoubleTapOnTheFaceZoomsToItFollowsItAndASecondOneComesBack() {
        val gl = FakeGles()
        val r = renderer(gl)
        val ctl = ViewerController(TestMoves.SQUAT, reduceMotion = false)
        ctl.camera.preset(OrbitCamera.Preset.FRONT, instant = true)
        var t = 1_000_000_000L
        fun run(play: Boolean): Int {
            var n = 0
            do {
                t += 16_666_667L
                val d = ctl.frame(t)
                if (d.pose) r.pose(ctl.time)
                if (d.draw) r.draw(0, 540, 1080, ctl.camera, HumanRenderer.Look.LIGHT)
                n++
            } while ((ctl.camera.moving || ctl.camera.pickPending || play) && n < 240)
            return n
        }
        r.setClip(TestMoves.SQUAT)
        ctl.setPlaying(false)
        run(false)
        val j = r.body.joints
        val vp = FloatArray(16); val e = FloatArray(3); val q = FloatArray(4)
        ctl.camera.viewProj(vp, 0, e)
        Mat4.transform(vp, 0, j[15].toFloat(), j[16].toFloat() + 0.05f, j[17].toFloat() + 0.09f, q)
        ctl.doubleTap(q[0] / q[3], q[1] / q[3])
        val frames = run(false)
        val cam = ctl.camera
        assertTrue("follows a body point", cam.followTri >= 0)
        assertEquals(3f, cam.zoom, 1e-3f)
        assertTrue("settles in under a second ($frames frames)", frames < 60)
        val tx = cam.cx + cam.offX; val ty = cam.cy + cam.offY; val tz = cam.cz + cam.offZ
        val dh = sqrt((tx - j[15]) * (tx - j[15]) + (ty - j[16]) * (ty - j[16]) + (tz - j[17]) * (tz - j[17]))
        assertTrue("the target is the head's middle, $dh m from the head joint", dh in 0.05..0.15)
        // the head goes down in the squat: the camera follows it
        ctl.setPlaying(true)
        val y0 = ty
        repeat(70) { t += 16_666_667L; val d = ctl.frame(t); if (d.pose) r.pose(ctl.time); if (d.draw) r.draw(0, 540, 1080, ctl.camera, HumanRenderer.Look.LIGHT) }
        assertTrue("the target went down with the head (${cam.cy + cam.offY} vs $y0)", cam.cy + cam.offY < y0 - 0.1f)
        ctl.setPlaying(false)
        run(false)
        // a second double-tap on the same part (the view's centre now) goes back to the default view
        ctl.doubleTap(0f, 0f)
        run(false)
        assertEquals(-1, cam.followTri); assertEquals(1f, cam.zoom, 1e-3f); assertEquals(0f, cam.offY, 1e-3f)
        // off the body (the backdrop's corner): a reset, no focus
        ctl.doubleTap(0.95f, 0.95f)
        run(false)
        assertEquals(-1, cam.followTri); assertEquals(1f, cam.zoom, 1e-3f)
        // the left knee: 2.5x, turning round the knee's middle (not its skin)
        ctl.camera.viewProj(vp, 0, e)
        val k = r.body.joints
        Mat4.transform(vp, 0, k[45].toFloat(), k[46].toFloat(), k[47].toFloat() + 0.06f, q)
        ctl.doubleTap(q[0] / q[3], q[1] / q[3])
        run(false)
        assertEquals(OrbitCamera.PART_ZOOM, cam.zoom, 1e-3f)
        val kx = cam.cx + cam.offX - k[45]; val ky = cam.cy + cam.offY - k[46]; val kz = cam.cz + cam.offZ - k[47]
        assertTrue("the knee's middle, ${sqrt(kx * kx + ky * ky + kz * kz)} m from the joint", sqrt(kx * kx + ky * ky + kz * kz) < 0.04)
    }

    @Test fun theRaycastHitsTheNearestSideOfTheBody() {
        val a = assets("f")
        val body = PosedBody(a.mesh, "f")
        body.update(TestMoves.SQUAT, 0.0)
        val hit = FloatArray(4)
        val j = body.joints
        // from 2 m in front of the pelvis straight back: hits the front at the belly, not the back
        val o = floatArrayOf(j[0].toFloat(), j[1].toFloat(), j[2].toFloat() + 2f)
        assertTrue(body.raycast(o, floatArrayOf(0f, 0f, -1f), hit))
        val p = FloatArray(3)
        body.surfacePoint(hit[0].toInt(), hit[1], hit[2], 0f, p)
        assertTrue("front surface (z ${p[2]})", p[2] > j[2] + 0.05)
        assertEquals(2f - (p[2] - j[2].toFloat()), hit[3], 1e-3f)
        assertFalse(body.raycast(floatArrayOf(3f, 1f, 3f), floatArrayOf(0f, 0f, 1f), hit))
    }

    private fun expectFormatError(block: () -> Unit) {
        try { block(); fail("expected a format error") } catch (_: TextureFormatException) {}
    }
}
