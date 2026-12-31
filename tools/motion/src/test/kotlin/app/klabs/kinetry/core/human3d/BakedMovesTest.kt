package app.klabs.kinetry.core.human3d

import app.klabs.kinetry.core.render3d.GenBody
import app.klabs.kinetry.core.render3d.KProp
import app.klabs.kinetry.core.render3d.PosedBody
import app.klabs.kinetry.motion.Bake
import app.klabs.kinetry.motion.MoveBaker
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Packs P2 pre-publish gates (reviews/3d-packs-plan.md §7 P2) on the committed baked files (tools/content/moves),
 * played through the app's own player ([BakedMove]), [BodyDeformer] and [PosedBody], both bodies:
 * - parity with the generator: <= 0.05 deg per joint, <= 0.1 mm pelvis and bell, at 400 times per move (outside
 *   any solver glitch the bake bridged: [MoveBaker.glitchTimes]; only the female LOD1 push-up family's left arm);
 * - the same deformed body: every vertex and the props within 0.5 mm of the generator's, 120 times per move (so every
 *   deformer-level check the generator's own tests run, M3BreakTest, M3MovesTest, DeformationTest, BellHoldTest,
 *   holds for what the app plays);
 * - loop seam: no pop and no velocity jump at the wrap or any key; angular acceleration within the move's bound
 *   (+2 % for the fit);
 * - contacts: planted soles never sink below the floor by more than 0.5 mm; in a still-standing move they slide
 *   <= 1 mm; the contact events match the generator's;
 * - joint limits: knee <= 150 deg;
 * - file checks: caps, the rig is that LOD's .kmesh SHA-256 in the body pack, the committed files are exactly what the baker makes.
 */
class BakedMovesTest {
    /** Both bodies at both LODs: each LOD plays its own bake. */
    private val variants = listOf("f" to 0, "f" to 1, "m" to 0, "m" to 1)
    private val manifest by lazy { Human3dManifest.parse(File(TestMoves.root, "tools/human3d/human3d-manifest.json").readText()) }

    @Test fun everyMoveTheGeneratorPlaysIsBakedForBothBodiesAndMapped() {
        val (moves, ex, ar) = Bake.moves()
        assertEquals(17, moves.size)
        assertEquals(moves.map { it.id }, TestMoves.ids)
        assertEquals(ex, TestMoves.exercises)
        assertEquals(ar, TestMoves.archetypes)
        // the batches (packs P3): every move baked for both bodies, each mapped from its exercise
        val batch = Bake.batches().flatMap { it.moves }.map { it.id }
        assertEquals(batch, GateMoves.batchIds)
        assertEquals(Bake.batches().flatMap { it.exercises.entries }.associate { it.key to it.value }, GateMoves.batchExercises)
        for ((sx, lod) in variants) for (id in GateMoves.ids) {
            val f = GateMoves.file(id, sx, lod)
            assertTrue(f.length() in 1..KMove.MAX_FILE.toLong(), "$id $sx size")
            val m = GateMoves.load(id, sx, lod)
            assertEquals(manifest.bodies.getValue(sx).lods[lod].sha256, m.rig, "$id $sx$lod rig")
        }
        val prop = KProp.read(TestMoves.propFile().readBytes())
        assertEquals(KProp.Material.STEEL, prop.groups[0].first)
    }

    @Test fun theCommittedFilesAreExactlyWhatTheBakerMakes() {
        H3dPacks.require()
        val out = Bake.bake(H3dPacks.dir, manifest)
        val committed = TestMoves.dir.listFiles().orEmpty().associate { it.name to it.readBytes() }
        assertEquals(out.files.keys, committed.keys)
        for ((n, b) in out.files) assertTrue(b.contentEquals(committed.getValue(n)), "$n differs from the bake")
        assertEquals(out.src, File(TestMoves.root, "tools/content/moves-src.json").readText())
        for ((b, text) in out.batches) assertEquals(text, File(TestMoves.root, "tools/content/batches/$b.json").readText(), "batches/$b.json")
    }

    @Test fun bakedMovesMatchTheGeneratorWithinTheParityTargets() {
        H3dPacks.require()
        val fails = ArrayList<String>()
        for ((sx, lod) in variants) {
            val frame = BodyFrame.of(H3dPacks.mesh(sx, lod), sx)
            val moves = Bake.allMoves()
            for (mv in moves) {
                val p = MoveBaker.parity(mv, frame, GateMoves.load(mv.id, sx, lod), extra = 400)
                val r = p.worstRot.max(); val q = p.worstPos.max()
                println("parity $sx$lod ${mv.id}: ${"%.4f".format(r)} deg, ${"%.4f".format(q * 1000)} mm")
                if (r > MoveBaker.ROT_TOL_DEG || q > MoveBaker.POS_TOL_M) fails += "$sx$lod ${mv.id}: $r deg, ${q * 1000} mm"
                val ev = MoveBaker.contactEvents(mv)
                val baked = GateMoves.load(mv.id, sx, lod)
                for (i in 0 until 997) {
                    val t = mv.period * (i + 0.5) / 997
                    // away from a change (the stored time is a float)
                    if (ev.any { abs(it.first - t) < 1e-5 }) continue
                    if (mv.contacts(t) != baked.contacts(t)) { fails += "$sx ${mv.id}: contacts differ at $t"; break }
                }
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    @Test fun theAppDeformsTheBakedMovesAsTheGeneratorDoes() {
        H3dPacks.require()
        val fails = ArrayList<String>()
        for ((sx, lod) in variants) {
            val mesh = H3dPacks.mesh(sx, lod)
            val app = PosedBody(mesh, sx)
            val moves = Bake.allMoves()
            for (mv in moves) {
                // a fresh generator per move, as the baker uses (P2 review: one reused across moves compared against
                // another state than the one baked)
                val gen = GenBody(mesh, sx)
                val baked = GateMoves.load(mv.id, sx, lod)
                // where the bake bridged a solver glitch it plays the bridge, not the generator's twitch
                val skip = MoveBaker.glitchTimes(mv, BodyFrame.of(mesh, sx))
                var worst = 0.0; var propWorst = 0.0; var planted = 0.0
                // inside a bridge the hands and feet still stay where the generator puts them (within 1 mm)
                for (w in skip) {
                    var t = w.start
                    while (t < w.endInclusive) {
                        gen.update(mv, t); app.update(baked, t)
                        for (q in PosedBody.CONTACT_JOINTS) for (c in 0 until 3) planted = max(planted, abs(gen.joints[3 * q + c] - app.joints[3 * q + c]))
                        t += 0.002
                    }
                }
                if (planted > 0.001) fails += "$sx$lod ${mv.id}: a bridged glitch moves a hand or foot ${planted * 1000} mm"
                for (i in 0 until 120) {
                    val t = mv.period * (i + 0.21) / 120
                    if (skip.any { t in it }) continue
                    gen.update(mv, t); app.update(baked, t)
                    for (k in 0 until mesh.vertexCount) for (c in 0 until 3) worst = max(worst, abs(gen.vertices[6 * k + c] - app.vertices[6 * k + c]).toDouble())
                    assertEquals(gen.propCount, app.propCount)
                    for (n in 0 until gen.propCount) for (c in 12..14) propWorst = max(propWorst, abs(gen.propM[16 * n + c] - app.propM[16 * n + c]).toDouble())
                }
                println("deform $sx$lod ${mv.id}: vertices ${"%.3f".format(worst * 1000)} mm, props ${"%.3f".format(propWorst * 1000)} mm")
                if (worst > 0.0005 || propWorst > 0.0005) fails += "$sx ${mv.id}: vertices ${worst * 1000} mm, props ${propWorst * 1000} mm"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    @Test fun bakedLoopsAreSmoothAndKeepTheirBounds() {
        H3dPacks.require()
        val fails = ArrayList<String>()
        for ((sx, lod) in variants) {
            val mesh = H3dPacks.mesh(sx, lod)
            val skel = Skeleton(mesh.bones, KMesh.LOGICAL.map { it to mesh.logicalBone(it) })
            for (id in GateMoves.ids) {
                val mv = GateMoves.load(id, sx, lod)
                val pose = Pose3d(); val bell = DoubleArray(12)
                val m = DoubleArray(12 * skel.boneCount); val j = DoubleArray(3 * Pose3d.N)
                fun at(t: Double) { mv.evaluate(t, pose, bell); skel.pose(pose, m, j) }
                fun omega(t0: Double, t1: Double): DoubleArray {
                    mv.evaluate(t0, pose, bell); val g0 = pose.rot.copyOf()
                    mv.evaluate(t1, pose, bell)
                    val rel = DoubleArray(9); val rv = DoubleArray(3); val out = DoubleArray(3 * Pose3d.N)
                    for (q in 0 until Pose3d.N) {
                        H3.mulBT(pose.rot, 9 * q, g0, 9 * q, rel, 0); H3.rotvec(rel, 0, rv, 0)
                        for (k in 0 until 3) out[3 * q + k] = Math.toDegrees(rv[k]) / (t1 - t0)
                    }
                    return out
                }
                at(mv.period - 1e-7); val end = j.copyOf(); at(0.0)
                var pop = 0.0
                for (i in end.indices) pop = max(pop, abs(end[i] - j[i]))
                val h = 1e-5
                var jump = 0.0
                for (tk in mv.keyTimes + doubleArrayOf(0.0, mv.period)) {
                    val wm = omega(tk - h, tk); val wp = omega(tk, tk + h)
                    for (q in 0 until Pose3d.N) {
                        val dx = wp[3 * q] - wm[3 * q]; val dy = wp[3 * q + 1] - wm[3 * q + 1]; val dz = wp[3 * q + 2] - wm[3 * q + 2]
                        jump = max(jump, sqrt(dx * dx + dy * dy + dz * dz))
                    }
                }
                val dt = 1.0 / 240
                var acc = 0.0
                var prev = omega(-dt, 0.0)
                var t = 0.0
                var knee = 0.0
                while (t < mv.period) {
                    val w = omega(t, t + dt)
                    for (q in 0 until Pose3d.N) {
                        val dx = w[3 * q] - prev[3 * q]; val dy = w[3 * q + 1] - prev[3 * q + 1]; val dz = w[3 * q + 2] - prev[3 * q + 2]
                        acc = max(acc, sqrt(dx * dx + dy * dy + dz * dz) / dt)
                    }
                    prev = w
                    at(t)
                    for (sd in 0 until 2) {
                        val o = 4 * sd
                        knee = max(knee, 180 - angle(j, Motion3d.HIP_L + o, Motion3d.KNEE_L + o, Motion3d.ANKLE_L + o))
                    }
                    t += dt
                }
                println("smooth $sx$lod $id: pop ${"%.4f".format(pop * 1e3)} mm, jump ${"%.2f".format(jump)} deg/s, accel ${"%.0f".format(acc)} (limit ${"%.0f".format(mv.maxAccel)}), knee ${"%.1f".format(knee)}")
                if (pop > 1e-4) fails += "$sx $id: loop pop ${pop * 1e3} mm"
                if (jump > 2.0) fails += "$sx $id: velocity jump $jump deg/s"
                // the fit may add a little over the generator's own peak (2 %)
                if (acc > 1.02 * mv.maxAccel) fails += "$sx $id: angular acceleration $acc deg/s^2"
                if (knee > 150.0) fails += "$sx $id: knee $knee deg"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    @Test fun plantedFeetStayOnTheFloor() {
        H3dPacks.require()
        val fails = ArrayList<String>()
        for ((sx, lod) in variants) {
            val mesh = H3dPacks.mesh(sx, lod)
            val app = PosedBody(mesh, sx)
            val ankle = intArrayOf(mesh.logicalBone("ankle_l"), mesh.logicalBone("toe_l"), mesh.logicalBone("ankle_r"), mesh.logicalBone("toe_r"))
            val foot = (0 until mesh.vertexCount).filter { v -> (0 until 4).any { k -> mesh.weights[4 * v + k] > 0.5 && mesh.joints[4 * v + k] in ankle } }
            for (id in GateMoves.ids) {
                val mv = GateMoves.load(id, sx, lod)
                var low = Double.MAX_VALUE
                var slide = 0.0
                var first: FloatArray? = null
                for (i in 0 until 200) {
                    val t = mv.period * i / 200
                    app.update(mv, t)
                    for (v in foot) low = min(low, app.vertices[6 * v + 1].toDouble())
                    // a standing move with both feet flat all loop: the soles stay where they are
                    if (mv.staticBalance && (0 until 200).all { (mv.contacts(mv.period * it / 200) and (Move3d.FOOT_L or Move3d.FOOT_R)) == (Move3d.FOOT_L or Move3d.FOOT_R) }) {
                        val cur = FloatArray(3 * foot.size) { app.vertices[6 * foot[it / 3] + it % 3] }
                        val f0 = first ?: cur.also { first = it }
                        for (k in foot.indices) {
                            if (f0[3 * k + 1] > 0.01f) continue // only the sole
                            val dx = cur[3 * k] - f0[3 * k]; val dz = cur[3 * k + 2] - f0[3 * k + 2]
                            slide = max(slide, sqrt((dx * dx + dz * dz).toDouble()))
                        }
                    }
                }
                println("floor $sx$lod $id: lowest foot vertex ${"%.2f".format(low * 1000)} mm, sole slide ${"%.2f".format(slide * 1000)} mm")
                if (low < -0.0005) fails += "$sx $id: foot ${low * 1000} mm below the floor"
                if (slide > 0.001) fails += "$sx $id: planted sole slides ${slide * 1000} mm"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    private fun angle(j: DoubleArray, a: Int, b: Int, c: Int): Double {
        val ux = j[3 * a] - j[3 * b]; val uy = j[3 * a + 1] - j[3 * b + 1]; val uz = j[3 * a + 2] - j[3 * b + 2]
        val vx = j[3 * c] - j[3 * b]; val vy = j[3 * c + 1] - j[3 * b + 1]; val vz = j[3 * c + 2] - j[3 * b + 2]
        val d = (ux * vx + uy * vy + uz * vz) / sqrt((ux * ux + uy * uy + uz * uz) * (vx * vx + vy * vy + vz * vz))
        return Math.toDegrees(kotlin.math.acos(d.coerceIn(-1.0, 1.0)))
    }
}
