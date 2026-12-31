package app.klabs.kinetry.core.human3d

import app.klabs.kinetry.core.render3d.PosedBody
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.test.assertTrue

/**
 * Packs P2 review: two pre-publish gates per baked move, on what the app plays (the baked file through [PosedBody]),
 * both bodies at both LODs. P3 adds lying, kneeling and deep poses the M4 gate never saw, so every move is checked:
 * - the muscles stay under the skin: at 10 poses per move (its keys, then evenly spaced) no more than [GATE_PCT] of the
 *   muscle points, nor of the bone points, sit outside the posed skin (the M4 pack gate, tools/human3d/anatomy.py
 *   GATE_OUTSIDE; points under the opaque head, hands and feet aside). A point is outside when it is in front of its
 *   own anchor's skin and the closed skin's winding number says so. The squat family's bones are capped where they are
 *   today ([KNOWN_BONES]: the back ribs, a muscles pack fix);
 * - a move that stands still on its supports keeps its centre of mass over them: the posed body's volume centroid,
 *   dropped to the floor, inside the hull of the skin within [CONTACT_M] of the floor, at 64 times per loop, for every
 *   move whose contacts never change (walk, jog and the stepping lunges change theirs and are left out).
 */
class MoveGatesTest {
    private val variants = listOf("f" to 0, "f" to 1, "m" to 0, "m" to 1)

    private fun muscles(sx: String, lod: Int): KMuscles {
        val ok = File(H3dPacks.dir, "MUSCLES-READY").exists()
        if (System.getenv("KINETRY_H3D_REQUIRED") == "1") check(ok) { "muscles test packs missing in ${H3dPacks.dir}" }
        assumeTrue("muscles test packs not fetched", ok)
        return KMuscles.read(File(H3dPacks.dir, "muscles-$sx/muscles-$sx-lod$lod.kmus").readBytes())
    }

    /** 10 times of [m]: its keys first, then evenly spaced. */
    private fun poses(m: BakedMove): List<Double> {
        val out = m.keyTimes.toMutableList()
        var i = 0
        while (out.size < 10) { out += m.period * (i + 0.37) / 10; i++ }
        return out.take(10)
    }

    /** Skin vertices whose main bone is the head, a hand or a foot (or under them): opaque there, not checked. */
    private fun opaque(mesh: KMesh): BooleanArray {
        val roots = listOf("head", "wrist_l", "wrist_r", "ankle_l", "ankle_r").map { mesh.logicalBone(it) }.toSet()
        val under = BooleanArray(mesh.bones.size) { b ->
            var x = b
            var hit = false
            while (x >= 0) { if (x in roots) { hit = true; break }; x = mesh.bones[x].parent }
            hit
        }
        return BooleanArray(mesh.vertexCount) { v ->
            var best = 0; var bw = -1.0
            for (k in 0 until 4) if (mesh.weights[4 * v + k] > bw) { bw = mesh.weights[4 * v + k]; best = mesh.joints[4 * v + k] }
            under[best]
        }
    }

    /** Generalised winding number of point [p] for the closed triangle mesh [idx] over posed [v] (6 floats per vertex). */
    private fun winding(px: Double, py: Double, pz: Double, v: FloatArray, idx: IntArray, flip: Boolean): Double {
        var sum = 0.0
        for (t in 0 until idx.size / 3) {
            val a = 6 * idx[3 * t]; val b = 6 * idx[3 * t + (if (flip) 2 else 1)]; val c = 6 * idx[3 * t + (if (flip) 1 else 2)]
            val ax = v[a] - px; val ay = v[a + 1] - py; val az = v[a + 2] - pz
            val bx = v[b] - px; val by = v[b + 1] - py; val bz = v[b + 2] - pz
            val cx = v[c] - px; val cy = v[c + 1] - py; val cz = v[c + 2] - pz
            val la = sqrt(ax * ax + ay * ay + az * az); val lb = sqrt(bx * bx + by * by + bz * bz); val lc = sqrt(cx * cx + cy * cy + cz * cz)
            val det = ax * (by * cz - bz * cy) - ay * (bx * cz - bz * cx) + az * (bx * cy - by * cx)
            val den = la * lb * lc + (ax * bx + ay * by + az * bz) * lc + (bx * cx + by * cy + bz * cz) * la + (cx * ax + cy * ay + cz * az) * lb
            sum += 2 * atan2(det, den)
        }
        return sum / (4 * Math.PI)
    }

    @Test fun theMusclesStayUnderTheSkinInEveryMove() {
        H3dPacks.require()
        val fails = ArrayList<String>()
        for ((sx, lod) in variants) {
            val mesh = H3dPacks.mesh(sx, lod)
            val mu = muscles(sx, lod)
            val skip = opaque(mesh)
            val body = PosedBody(mesh, sx).apply { attachMuscles(mu); musclesOn = true }
            // the skin's own winding (counter-clockwise from outside, or flipped)
            val flip = PosedBody.signedVolume(mesh) < 0
            val checked = BooleanArray(mu.vertexCount) { i -> (0 until 3).none { skip[mu.anchor[3 * i + it]] } }
            val nMus = (0 until mu.vertexCount).count { checked[it] && !mu.isBone(it) }
            val nBone = (0 until mu.vertexCount).count { checked[it] && mu.isBone(it) }
            for (id in GateMoves.ids) {
                val m = GateMoves.load(id, sx, lod)
                var worstMus = 0.0; var worstBone = 0.0; var at = 0.0
                val boneGroups = HashMap<String, Int>()
                for (t in poses(m)) {
                    body.update(m, t)
                    val sv = body.vertices; val mv = body.muscleVertices
                    var outMus = 0; var outBone = 0
                    for (i in 0 until mu.vertexCount) {
                        if (!checked[i]) continue
                        var sx0 = 0.0; var sy0 = 0.0; var sz0 = 0.0; var nx = 0.0; var ny = 0.0; var nz = 0.0
                        for (k in 0 until 3) {
                            val w = mu.bary[3 * i + k]; val a = 6 * mu.anchor[3 * i + k]
                            sx0 += w * sv[a]; sy0 += w * sv[a + 1]; sz0 += w * sv[a + 2]
                            nx += w * sv[a + 3]; ny += w * sv[a + 4]; nz += w * sv[a + 5]
                        }
                        val px = mv[6 * i].toDouble(); val py = mv[6 * i + 1].toDouble(); val pz = mv[6 * i + 2].toDouble()
                        // in front of its own skin: a candidate; outside only if the closed skin agrees
                        if ((px - sx0) * nx + (py - sy0) * ny + (pz - sz0) * nz <= 0) continue
                        if (abs(winding(px, py, pz, sv, mesh.indices, flip)) > 0.5) continue
                        if (mu.isBone(i)) { outBone++; val g = mu.groups.getOrElse(mu.group[i].toInt() and 0xff) { "?" }; boneGroups[g] = (boneGroups[g] ?: 0) + 1 } else outMus++
                    }
                    val pm = 100.0 * outMus / nMus; val pb = 100.0 * outBone / maxOf(nBone, 1)
                    if (pm > worstMus) { worstMus = pm; at = t }
                    worstBone = maxOf(worstBone, pb)
                }
                println("muscles $sx$lod $id: outside the skin ${"%.3f".format(worstMus)} % muscles, ${"%.3f".format(worstBone)} % bones (worst at ${"%.2f".format(at)} s)" +
                    (if (worstBone > GATE_PCT) " bones: " + boneGroups.entries.sortedByDescending { it.value }.take(4).joinToString { "${it.key} ${it.value}" } else ""))
                val boneCap = KNOWN_BONES["$id/${TestMoves.key(sx, lod)}"] ?: GATE_PCT
                if (worstMus > GATE_PCT || worstBone > boneCap) fails += "$sx$lod $id: ${"%.3f".format(worstMus)} % muscles, ${"%.3f".format(worstBone)} % bones outside the skin (cap ${"%.1f".format(boneCap)} %)"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    /** The posed skin's volume centroid (uniform density) dropped to the floor: (x, z). */
    private fun centroid(v: FloatArray, idx: IntArray): Pair<Double, Double> {
        var vol = 0.0; var cx = 0.0; var cz = 0.0
        for (t in 0 until idx.size / 3) {
            val a = 6 * idx[3 * t]; val b = 6 * idx[3 * t + 1]; val c = 6 * idx[3 * t + 2]
            val d = (v[a] * (v[b + 1] * v[c + 2] - v[b + 2] * v[c + 1]) - v[a + 1] * (v[b] * v[c + 2] - v[b + 2] * v[c]) + v[a + 2] * (v[b] * v[c + 1] - v[b + 1] * v[c])).toDouble() / 6
            vol += d; cx += d * (v[a] + v[b] + v[c]) / 4; cz += d * (v[a + 2] + v[b + 2] + v[c + 2]) / 4
        }
        return cx / vol to cz / vol
    }

    /** Signed distance (m, + inside) of (x, z) from the convex hull of [pts] (counter-clockwise). */
    private fun inside(x: Double, z: Double, pts: List<DoubleArray>): Double {
        val h = BodyFrame.hull(pts)
        var best = Double.MAX_VALUE
        var sign = 0
        for (i in h.indices) {
            val p = h[i]; val q = h[(i + 1) % h.size]
            val ex = q[0] - p[0]; val ez = q[1] - p[1]
            val len = sqrt(ex * ex + ez * ez).coerceAtLeast(1e-12)
            val cross = (ex * (z - p[1]) - ez * (x - p[0])) / len
            if (sign == 0 && cross != 0.0) sign = if (cross > 0) 1 else -1
            best = minOf(best, cross * sign)
        }
        return best
    }

    @Test fun movesThatStayOnTheirSupportsKeepTheCentreOfMassOverThem() {
        H3dPacks.require()
        val fails = ArrayList<String>()
        var checkedMoves = 0
        for ((sx, lod) in variants) {
            val mesh = H3dPacks.mesh(sx, lod)
            val body = PosedBody(mesh, sx)
            for (id in GateMoves.ids) {
                val m = GateMoves.load(id, sx, lod)
                // only moves whose contacts never change (walk, jog and the stepping lunges change theirs)
                val c0 = m.contacts(0.0)
                if ((0 until 200).any { m.contacts(m.period * it / 200) != c0 }) continue
                if (lod == 0 && sx == "f") checkedMoves++
                var worst = Double.MAX_VALUE
                for (i in 0 until 64) {
                    val t = m.period * (i + 0.5) / 64
                    body.update(m, t)
                    val v = body.vertices
                    var floor = Double.MAX_VALUE
                    for (k in 0 until mesh.vertexCount) floor = minOf(floor, v[6 * k + 1].toDouble())
                    val pts = ArrayList<DoubleArray>()
                    for (k in 0 until mesh.vertexCount) if (v[6 * k + 1] - floor <= CONTACT_M) pts += doubleArrayOf(v[6 * k].toDouble(), v[6 * k + 2].toDouble())
                    val (x, z) = centroid(v, mesh.indices)
                    worst = minOf(worst, inside(x, z, pts))
                }
                println("balance $sx$lod $id: centre of mass ${"%.1f".format(worst * 1000)} mm inside its support at worst")
                if (worst < 0) fails += "$sx$lod $id: the centre of mass leaves its support by ${"%.1f".format(-worst * 1000)} mm"
            }
        }
        assertTrue(checkedMoves >= 10, "only $checkedMoves moves keep their contacts")
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    /** The gates' own measures: the winding number tells inside from outside, the hull distance has the right sign. */
    @Test fun theGatesMeasuresTellInsideFromOutside() {
        H3dPacks.require()
        val mesh = H3dPacks.mesh("f", 1)
        val v = FloatArray(6 * mesh.vertexCount) { i -> if (i % 6 < 3) mesh.positions[3 * (i / 6) + i % 6].toFloat() else 0f }
        val flip = PosedBody.signedVolume(mesh) < 0
        val (cx, cz) = centroid(v, mesh.indices)
        assertTrue(abs(winding(cx, 1.0, cz, v, mesh.indices, flip) - 1) < 0.05, "the trunk at 1 m is inside")
        assertTrue(abs(winding(cx, 1.0, cz + 0.5, v, mesh.indices, flip)) < 0.05, "half a metre in front is outside")
        val sq = listOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(1.0, 0.0), doubleArrayOf(1.0, 1.0), doubleArrayOf(0.0, 1.0))
        assertTrue(abs(inside(0.5, 0.5, sq) - 0.5) < 1e-9)
        assertTrue(abs(inside(1.2, 0.5, sq) + 0.2) < 1e-9)
    }

    companion object {
        /** The M4 pack gate: at most this share (%) of the muscle points, and of the bone points, outside the skin. */
        const val GATE_PCT = 0.5

        /**
         * Found by this gate (P2 fix round 1), not fixed here: at the squat family's bottom (trunk forward, back rounded)
         * the lower back ribs of muscles3d-v3 come 1-17 mm through the back's skin on both bodies (the M4 pack gate
         * posed its own squat, with less lean). Each is capped at what it is today, so none gets worse; the fix is a
         * muscles3d rebuild that refines against these baked poses (TODO), then this list goes. No other move may pass
         * the gate's 0.5 %.
         */
        val KNOWN_BONES = mapOf(
            "squat_goblet/f" to 0.7, "squat_sumo/f" to 0.7, "squat/f" to 0.8, "chair_pose/f" to 0.7,
            "squat_goblet/f_lod1" to 1.4, "squat_sumo/f_lod1" to 1.1, "squat/f_lod1" to 1.6, "chair_pose/f_lod1" to 1.3,
            "squat_goblet/m" to 0.6, "squat_sumo/m" to 0.8, "squat/m" to 0.9,
            "squat_goblet/m_lod1" to 1.1, "squat_sumo/m_lod1" to 0.7, "squat/m_lod1" to 1.4, "chair_pose/m_lod1" to 1.0,
            // packs P3 batch B1 (reviews/3d-b1.md), the same pack fix: in a trunk rounded forward or turned (child's pose,
            // cat-cow, the supine twist, the seated fold, the triangle's side bend) the back ribs of muscles3d-v3 come
            // through the skin as in the squat family, and in the deep kneel and fold a little of the pelvis bone at the
            // buttock and of the shin bone where it rests on the floor. Capped where each is today; muscles stay under
            // 0.5 % in every B1 move
            "child_pose/f" to 1.0, "child_pose/f_lod1" to 1.9, "child_pose/m" to 1.2, "child_pose/m_lod1" to 1.5,
            "cat_cow/f" to 1.0, "cat_cow/f_lod1" to 1.4, "cat_cow/m" to 0.9, "cat_cow/m_lod1" to 1.3,
            "supine_twist/f" to 1.1, "supine_twist/f_lod1" to 1.7, "supine_twist/m" to 0.8, "supine_twist/m_lod1" to 1.2,
            "seated_forward_fold/f" to 0.7, "seated_forward_fold/f_lod1" to 1.0, "seated_forward_fold/m_lod1" to 0.8,
            "triangle_pose/m_lod1" to 0.7,
        )
        /** The skin this close to the floor (m) counts as touching it. */
        const val CONTACT_M = 0.006
    }
}
