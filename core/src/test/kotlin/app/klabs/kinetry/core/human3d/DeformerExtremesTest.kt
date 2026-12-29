package app.klabs.kinetry.core.human3d

import app.klabs.kinetry.core.render3d.PosedBody
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.assertTrue

/**
 * Tester (M1+M2): the deformer and the posed body at pose extremes past every corrective's key (knee 165, hip
 * flexion 140, arms straight up and across, full pronation, everything at once), clip times far outside the loop,
 * and the loop wrap on the mesh itself. Nothing may come out NaN, normals stay unit, nothing flies off.
 */
class DeformerExtremesTest {
    private val sexes = listOf("f", "m")

    private fun rod(ax: DoubleArray, deg: Double) = DoubleArray(9).also { H3.rodrigues(ax[0], ax[1], ax[2], deg * H3.DEG, it, 0) }
    private fun mulv(m: DoubleArray, v: DoubleArray) = DoubleArray(3).also { H3.apply(m, 0, v, 0, it, 0) }
    private fun swing(u: DoubleArray, v: DoubleArray) = DoubleArray(9).also { H3.swing(u[0], u[1], u[2], v[0], v[1], v[2], it, 0) }
    private val X = doubleArrayOf(1.0, 0.0, 0.0)
    private val Y = doubleArrayOf(0.0, 1.0, 0.0)
    private val DOWN = doubleArrayOf(0.0, -1.0, 0.0)
    private val UP = doubleArrayOf(0.0, 1.0, 0.0)

    /** Extreme poses beyond the fixture set: each joint pushed past its corrective key. */
    private fun extremes(skel: Skeleton): Map<String, Pose3d> {
        val rest = Array(Pose3d.N) { DoubleArray(3).also { r -> skel.restJoint(it, r, 0) } }
        fun dir(a: String, b: String): DoubleArray {
            val p = rest[Pose3d.index(a)]; val q = rest[Pose3d.index(b)]
            val d = doubleArrayOf(q[0] - p[0], q[1] - p[1], q[2] - p[2])
            val n = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
            return doubleArrayOf(d[0] / n, d[1] / n, d[2] / n)
        }
        val out = LinkedHashMap<String, Pose3d>()
        fun pose(name: String, f: (Pose3d, String, Double) -> Unit) {
            val p = Pose3d()
            for (s in listOf("l", "r")) f(p, s, if (s == "l") 1.0 else -1.0)
            out[name] = p
        }
        fun Pose3d.put(j: String, m: DoubleArray) = set(Pose3d.index(j), m)
        pose("knee165") { p, s, _ ->
            p.put("hip_$s", swing(dir("hip_$s", "knee_$s"), DOWN)); p.put("knee_$s", swing(dir("knee_$s", "ankle_$s"), mulv(rod(X, 165.0), DOWN)))
        }
        pose("hipflex140abd30") { p, s, sg ->
            p.put("hip_$s", swing(dir("hip_$s", "knee_$s"), mulv(rod(doubleArrayOf(0.0, 0.0, 1.0), sg * 30.0), mulv(rod(X, -140.0), DOWN))))
        }
        pose("armsUp180") { p, s, _ ->
            p.put("arm_$s", swing(dir("arm_$s", "elbow_$s"), UP)); p.put("elbow_$s", swing(dir("elbow_$s", "wrist_$s"), UP))
        }
        pose("armsAcross") { p, s, sg ->
            val t = doubleArrayOf(-sg * 0.9, 0.0, 0.43)
            p.put("arm_$s", swing(dir("arm_$s", "elbow_$s"), t)); p.put("elbow_$s", swing(dir("elbow_$s", "wrist_$s"), doubleArrayOf(-sg * 0.2, 0.0, -0.98)))
        }
        pose("pron180elbow160") { p, s, sg ->
            val upper = dir("arm_$s", "elbow_$s"); val fore = dir("elbow_$s", "wrist_$s")
            val axis = doubleArrayOf(upper[1] * 1 - upper[2] * 0, upper[2] * 0 - upper[0] * 1, 0.0)
            p.put("elbow_$s", swing(fore, mulv(rod(axis, 160.0), upper)))
            p.put("wrist_$s", rod(fore, sg * 180.0))
        }
        pose("everything") { p, s, sg ->
            p.put("hip_$s", swing(dir("hip_$s", "knee_$s"), mulv(rod(X, -140.0), DOWN)))
            p.put("knee_$s", swing(dir("knee_$s", "ankle_$s"), mulv(rod(X, 160.0), DOWN)))
            p.put("ankle_$s", rod(X, -40.0))
            p.put("arm_$s", swing(dir("arm_$s", "elbow_$s"), UP)); p.put("elbow_$s", swing(dir("elbow_$s", "wrist_$s"), doubleArrayOf(-sg, 0.0, 0.0)))
            p.put("wrist_$s", rod(dir("elbow_$s", "wrist_$s"), sg * 170.0))
            p.put("clav_$s", rod(doubleArrayOf(0.0, 0.0, 1.0), sg * 25.0))
            for (j in listOf("spine1", "spine2", "spine3")) p.put(j, rod(X, 55.0))
            p.put("neck", rod(Y, 80.0)); p.put("head", rod(X, -60.0))
        }
        // the arm straight up against its rest direction (a 180 degree swing: the antiparallel case)
        pose("armAntiparallel") { p, s, _ ->
            val u = dir("arm_$s", "elbow_$s")
            p.put("arm_$s", swing(u, doubleArrayOf(-u[0], -u[1], -u[2])))
        }
        for (n in PoseKeys.FIXTURE) out[n] = PoseKeys.pose(n, skel)
        return out
    }

    @Test fun extremePosesStayFiniteWithUnitNormalsAndNothingFliesOff() {
        val fails = ArrayList<String>()
        for (sx in sexes) for (lod in 0..1) {
            val mesh = H3dPacks.mesh(sx, lod)
            val body = PosedBody(mesh, sx)
            val skel = Skeleton.of(mesh)
            for ((name, p) in extremes(skel)) {
                body.update(p)
                val v = body.vertices
                val j = body.joints
                var bad = 0; var far = 0; var maxLenErr = 0f
                for (i in 0 until mesh.vertexCount) {
                    val o = 6 * i
                    if ((0 until 6).any { !v[o + it].isFinite() }) { bad++; continue }
                    val l = sqrt(v[o + 3] * v[o + 3] + v[o + 4] * v[o + 4] + v[o + 5] * v[o + 5])
                    maxLenErr = maxOf(maxLenErr, abs(l - 1f))
                    val dx = v[o] - j[0]; val dy = v[o + 1] - j[1]; val dz = v[o + 2] - j[2]
                    if (sqrt(dx * dx + dy * dy + dz * dz) > 1.6) far++
                }
                val id = "$sx lod$lod $name"
                if (bad > 0) fails += "$id: $bad vertices not finite"
                if (far > 0) fails += "$id: $far vertices over 1.6 m from the pelvis"
                if (maxLenErr > 1e-3f) fails += "$id: a normal of length 1 ± $maxLenErr"
                if (!j.all { it.isFinite() }) fails += "$id: joints not finite"
                if (!body.deformer.shapeWeights.all { it.isFinite() && it in 0.0..1.0 }) fails += "$id: shape weights ${body.deformer.shapeWeights.toList()}"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    @Test fun clipTimesFarOutsideTheLoopGiveTheWrappedPose() {
        for (sx in sexes) {
            val frame = BodyFrame.of(H3dPacks.mesh(sx, 1), sx)
            val m = Motion3d(frame)
            val a = Pose3d(); val b = Pose3d()
            for (clip in SquatClips.ALL) {
                for (t in listOf(0.3, 1.9, clip.period - 1e-9)) {
                    for (k in listOf(-3.0, 1.0, 1000.0, 1e6)) {
                        m.evaluate(clip, t, a)
                        m.evaluate(clip, t + k * clip.period, b)
                        var d = 0.0
                        for (i in a.rot.indices) d = maxOf(d, abs(a.rot[i] - b.rot[i]))
                        for (i in 0 until 3) d = maxOf(d, abs(a.root[i] - b.root[i]))
                        assertTrue(d < 1e-6, "$sx ${clip.id} t=$t + $k periods differs by $d")
                        assertTrue(b.rot.all { it.isFinite() } && b.root.all { it.isFinite() })
                    }
                }
            }
        }
    }

    @Test fun theLoopWrapHasNoPopOnTheMesh() {
        val fails = ArrayList<String>()
        for (sx in sexes) {
            val body = PosedBody(H3dPacks.mesh(sx, 1), sx)
            for (clip in SquatClips.ALL) {
                val h = 1.0 / 60
                body.update(clip, clip.period - h)
                val a = body.vertices.copyOf()
                body.update(clip, 0.0)
                val b = body.vertices.copyOf()
                body.update(clip, h)
                val c = body.vertices.copyOf()
                var jump = 0.0; var step = 0.0
                for (i in 0 until a.size / 6) {
                    val o = 6 * i
                    val ab = sqrt((0 until 3).sumOf { ((a[o + it] - b[o + it]) * (a[o + it] - b[o + it])).toDouble() })
                    val bc = sqrt((0 until 3).sumOf { ((b[o + it] - c[o + it]) * (b[o + it] - c[o + it])).toDouble() })
                    jump = maxOf(jump, abs(ab - bc)); step = maxOf(step, ab)
                }
                // one vsync of motion either side of the wrap: the two steps agree to 1 mm, no step over 5 mm
                if (jump > 1e-3 || step > 5e-3) fails += "$sx ${clip.id}: step ${step * 1e3} mm, uneven by ${jump * 1e3} mm at the wrap"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    @Test fun feetStayPlantedOnTheMeshThroughEveryLoop() {
        val fails = ArrayList<String>()
        for (sx in sexes) {
            val mesh = H3dPacks.mesh(sx, 1)
            val body = PosedBody(mesh, sx)
            // the sole: the lowest 2 % of the rest mesh, under each foot
            val y = (0 until mesh.vertexCount).map { mesh.positions[3 * it + 1] }
            val y0 = y.minOrNull()!!
            val sole = (0 until mesh.vertexCount).filter { mesh.positions[3 * it + 1] < y0 + 0.012 }
            for (clip in SquatClips.ALL) {
                body.update(clip, 0.0)
                val start = sole.map { floatArrayOf(body.vertices[6 * it], body.vertices[6 * it + 1], body.vertices[6 * it + 2]) }
                var slide = 0f
                for (i in 1..60) {
                    body.update(clip, clip.period * i / 60)
                    for ((k, v) in sole.withIndex()) {
                        val p = start[k]
                        val dx = body.vertices[6 * v] - p[0]; val dy = body.vertices[6 * v + 1] - p[1]; val dz = body.vertices[6 * v + 2] - p[2]
                        slide = maxOf(slide, sqrt(dx * dx + dy * dy + dz * dz))
                    }
                }
                if (slide > 0.004f) fails += "$sx ${clip.id}: a sole vertex moved ${slide * 1e3} mm"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }
}
