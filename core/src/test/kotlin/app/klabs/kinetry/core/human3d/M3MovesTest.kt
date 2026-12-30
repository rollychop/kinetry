package app.klabs.kinetry.core.human3d

import org.junit.Test
import java.lang.management.ManagementFactory
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.test.assertTrue

/**
 * The M3 hard tests on the CPU-deformed LOD0 meshes of the published packs, for every M3 move ([Moves3d.M3]):
 * - contact: whatever the move plants ([Move3d.contacts]: flat feet, balls of the feet, hands, knees) does not slide:
 *   each of the region's vertices moves less than 2 mm along the floor from the moment it touches it (within 1 mm)
 *   until it lifts (hand locking for planted hands); a walk's or jog's stance foot is measured against the ground (the
 *   belt) it stands on;
 * - nothing goes more than 2 mm through the floor;
 * - the centre of mass stays at least 2 cm inside the support polygon of what is planted (moves with
 *   [Move3d.staticBalance]);
 * - knees and elbows keep at least 85 % of their straight outer radius at the move's deepest frame (R13);
 * - the loop has no pop, and angular velocity is continuous at every key and the wrap (motion fixtures, no packs);
 * - a held prop has no body vertex inside it (a hand's skin may press 2 mm on the steel), and the two hands never
 *   touch or pass through each other (2 mm apart).
 */
class M3MovesTest {
    private val sexes = listOf("f", "m")

    private fun dominant(mesh: KMesh, i: Int): Int {
        var best = 0; var bw = -1.0
        for (k in 0 until 4) if (mesh.weights[4 * i + k] > bw) { bw = mesh.weights[4 * i + k]; best = mesh.joints[4 * i + k] }
        return best
    }

    /** Candidate vertices of each contact bit (bit index -> vertex ids). */
    private fun regions(mesh: KMesh, frame: BodyFrame): Map<Int, IntArray> {
        val skel = Skeleton.of(mesh)
        val lb = skel.logicalBone
        val out = HashMap<Int, IntArray>()
        val p = mesh.positions
        for (sd in 0..1) {
            val ank = lb[if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R]
            val toe = lb[if (sd == 0) Motion3d.TOE_L else Motion3d.TOE_R]
            val wr = lb[if (sd == 0) Motion3d.WRIST_L else Motion3d.WRIST_R]
            val sy = if (sd == 0) frame.soleYL else frame.soleYR
            val kn = if (sd == 0) Motion3d.KNEE_L else Motion3d.KNEE_R
            val kx = frame.bones[lb[kn]].bind
            out[if (sd == 0) 0 else 1] = (0 until mesh.vertexCount).filter { val b = dominant(mesh, it); (b == ank || b == toe) && p[3 * it + 1] < sy + BodyFrame.SOLE_HEIGHT }.toIntArray()
            out[if (sd == 0) 2 else 3] = (0 until mesh.vertexCount).filter { dominant(mesh, it) == toe && p[3 * it + 1] < sy + BodyFrame.SOLE_HEIGHT }.toIntArray()
            out[if (sd == 0) 4 else 5] = (0 until mesh.vertexCount).filter { dominant(mesh, it) == wr }.toIntArray()
            out[if (sd == 0) 6 else 7] = (0 until mesh.vertexCount).filter {
                val dx = p[3 * it] - kx[0]; val dy = p[3 * it + 1] - kx[1]; val dz = p[3 * it + 2] - kx[2]
                dx * dx + dy * dy + dz * dz < 0.08 * 0.08
            }.toIntArray()
        }
        return out
    }

    @Test
    fun movesOnTheMesh() {
        val fails = ArrayList<String>()
        for (sx in sexes) {
            val mesh = H3dPacks.mesh(sx)
            val body = app.klabs.kinetry.core.render3d.PosedBody(mesh, sx)
            val frame = body.frame
            val motion = body.motion
            val skel = Skeleton.of(mesh)
            val d = body.deformer
            val m = DoubleArray(12 * skel.boneCount)
            val pose = Pose3d()
            val reg = regions(mesh, frame)
            val straight = DoubleArray(4)
            d.grip = 0.0
            d.deform(PoseKeys.pose("knee0", skel), m)
            for (s in 0..1) straight[s] = Hinges.knee(mesh, d, s)
            d.deform(PoseKeys.pose("elbow0", skel), m)
            for (s in 0..1) straight[2 + s] = Hinges.elbow(mesh, d, s)
            for (move in Moves3d.M3) {
                val n = 160
                val times = (DoubleArray(n) { move.period * it / n } + move.keyTimes).sorted().distinct()
                val pos = Array(times.size) { DoubleArray(0) }
                val ground = DoubleArray(times.size)
                var minY = 1e9; var minMargin = 1e9; var lowWhat = ""; var miss = 0.0; var missAt = 0.0
                var inProp = 0; var inPropAt = 0.0
                val handBones = setOf(skel.logicalBone[Motion3d.WRIST_L], skel.logicalBone[Motion3d.WRIST_R])
                val handL = (0 until mesh.vertexCount).filter { dominant(mesh, it) == skel.logicalBone[Motion3d.WRIST_L] }.toIntArray()
                val handR = (0 until mesh.vertexCount).filter { dominant(mesh, it) == skel.logicalBone[Motion3d.WRIST_R] }.toIntArray()
                var handGap = 1.0; var handGapAt = 0.0
                for ((i, t) in times.withIndex()) {
                    body.update(move, t)
                    val n = Props.inside(body, mesh, isHand = { dominant(mesh, it) in handBones })
                    if (i % 7 == 0) { val g = HandGap.of(d.positions, handL, handR); if (g < handGap) { handGap = g; handGapAt = t } }
                    if (n > inProp) { inProp = n; inPropAt = t; if (System.getenv("H3D_DEBUG") == "1") { println("inside ${move.id} $sx t=$t: " + Props.whoInside.keys.groupBy { skel.bones[dominant(mesh, it)].name }.mapValues { it.value.size }); } }
                    Props.whoInside.clear()
                    pos[i] = d.positions.copyOf()
                    ground[i] = motion.groundShift
                    if (motion.ikMiss > miss) { miss = motion.ikMiss; missAt = t }
                    for (v in 0 until mesh.vertexCount) if (d.positions[3 * v + 1] < minY) { minY = d.positions[3 * v + 1]; lowWhat = "${skel.bones[dominant(mesh, v)].name} at ${"%.2f".format(t)} s" }
                    if (move.staticBalance) minMargin = min(minMargin, motion.comMargin)
                }
                // contacts: every maximal run of samples with a bit set
                var slide = 0.0; var slideWhat = ""; var band = 0.0
                for (bit in 0 until 8) {
                    var i = 0
                    while (i < times.size) {
                        if (move.contacts(times[i]) and (1 shl bit) == 0) { i++; continue }
                        var j = i
                        while (j + 1 < times.size && move.contacts(times[j + 1]) and (1 shl bit) != 0) j++
                        val cand = reg.getValue(bit)
                        val on = cand.filter { pos[i][3 * it + 1] < CONTACT_Y }
                        if (on.isEmpty()) fails += "$sx ${move.id}: ${BITS[bit]} planted at ${"%.2f".format(times[i])} s but not on the floor"
                        // sliding is moving along the floor while touching it: each vertex from the sample it comes
                        // within TOUCH_Y of the floor until it lifts (a heel or a ball rolling onto or off it), against
                        // the ground under it (a gait's belt); the floor check covers going down
                        for (v in cand) {
                            var at = -1
                            for (k in i..j) {
                                if (pos[k][3 * v + 1] >= TOUCH_Y) { at = -1; continue }
                                if (at < 0) { at = k; continue }
                                val dx = pos[k][3 * v] - pos[at][3 * v]
                                val dz = pos[k][3 * v + 2] - pos[at][3 * v + 2] + (ground[k] - ground[at])
                                val dd = sqrt(dx * dx + dz * dz)
                                if (dd > slide) { slide = dd; slideWhat = "${BITS[bit]} ${"%.2f".format(times[at])}-${"%.2f".format(times[k])} s" }
                            }
                        }
                        // for information: the old measure (every vertex within CONTACT_Y when the region lands, a heel's
                        // roll counted as slide)
                        for (k in i..j) for (v in on) {
                            if (pos[k][3 * v + 1] >= CONTACT_Y) continue
                            val dx = pos[k][3 * v] - pos[i][3 * v]
                            val dz = pos[k][3 * v + 2] - pos[i][3 * v + 2] + (ground[k] - ground[i])
                            band = maxOf(band, sqrt(dx * dx + dz * dz))
                        }
                        i = j + 1
                    }
                }
                // knees and elbows at the deepest frame
                body.update(move, move.stillTime())
                var knee = 1e9; var elbow = 1e9
                for (s in 0..1) {
                    knee = min(knee, Hinges.knee(mesh, d, s) / straight[s])
                    elbow = min(elbow, Hinges.elbow(mesh, d, s) / straight[2 + s])
                }
                println(
                    "m3 $sx ${move.id}: slide ${"%.2f".format(slide * 1e3)} mm ($slideWhat; 6 mm band ${"%.2f".format(band * 1e3)}), lowest ${"%.2f".format(minY * 1e3)} mm ($lowWhat), " +
                        (if (move.staticBalance) "CoM margin ${"%.1f".format(minMargin * 100)} cm, " else "") +
                        "IK miss ${"%.2f".format(miss * 1e3)} mm, ${if (move.prop != Prop.NONE) "in prop $inProp, " else ""}hands ${"%.1f".format(handGap * 1e3)} mm apart, knee ${"%.3f".format(knee)}, elbow ${"%.3f".format(elbow)} at ${"%.2f".format(move.stillTime())} s",
                )
                val id = "$sx ${move.id}"
                if (inProp > 0) fails += "$id: $inProp body vertices inside the held prop at $inPropAt s"
                if (handGap < 0.002) fails += "$id: the hands come within ${handGap * 1e3} mm of each other at $handGapAt s"
                if (miss > 0.0005) fails += "$id: a limb misses its target by ${miss * 1e3} mm at $missAt s"
                if (slide >= 0.002) fails += "$id: contact slides ${slide * 1e3} mm ($slideWhat)"
                if (minY < -0.002) fails += "$id: ${-minY * 1e3} mm through the floor"
                if (move.staticBalance && minMargin < 0.02) fails += "$id: CoM only ${minMargin * 100} cm inside the support"
                if (knee < 0.85) fails += "$id: knee keeps $knee of its outer radius"
                if (elbow < 0.85) fails += "$id: elbow keeps $elbow of its outer radius"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    private class Run(val frame: BodyFrame) {
        val motion = Motion3d(frame)
        val skel = frame.skeleton()
        val pose = Pose3d()
        val m = DoubleArray(12 * skel.boneCount)
        val j = DoubleArray(3 * Pose3d.N)
        fun at(c: Move3d, t: Double) { motion.evaluate(c, t, pose); skel.pose(pose, m, j) }
    }

    private fun omega(r: Run, c: Move3d, t0: Double, t1: Double): DoubleArray {
        val g0 = DoubleArray(9 * Pose3d.N); val out = DoubleArray(3 * Pose3d.N)
        r.at(c, t0); System.arraycopy(r.motion.globals, 0, g0, 0, g0.size)
        r.at(c, t1)
        val rel = DoubleArray(9); val rv = DoubleArray(3)
        for (j in 0 until Pose3d.N) {
            H3.mulBT(r.motion.globals, 9 * j, g0, 9 * j, rel, 0)
            H3.rotvec(rel, 0, rv, 0)
            for (k in 0 until 3) out[3 * j + k] = Math.toDegrees(rv[k]) / (t1 - t0)
        }
        return out
    }

    @Test
    fun smoothLoopsWithoutPops() {
        val fails = ArrayList<String>()
        for (sx in sexes) {
            val frame = BodyFrameTest.load(sx)
            for (move in Moves3d.M3) {
                val r = Run(frame)
                r.at(move, move.period - 1e-7)
                val end = r.j.copyOf()
                r.at(move, 0.0)
                var pop = 0.0
                for (i in end.indices) pop = max(pop, abs(end[i] - r.j[i]))
                // the skeleton's FK agrees with the motion layer's own joints
                var gap = 0.0
                for (i in r.j.indices) gap = max(gap, abs(r.j[i] - r.motion.joints[i]))
                // deterministic
                r.at(move, 1.234); val a = r.m.copyOf()
                r.at(move, 0.3); r.at(move, 1.234)
                var det = 0.0
                for (i in a.indices) det = max(det, abs(a[i] - r.m[i]))
                // a kink shows as a jump whatever the step; a smooth curve's own acceleration adds accel * h, so a
                // short step keeps hard gait accelerations (up to ~36000 deg/s^2) from reading as a kink
                val h = 1e-5
                var jump = 0.0
                for (tk in move.keyTimes + doubleArrayOf(0.0, move.period)) {
                    val wm = omega(r, move, tk - h, tk); val wp = omega(r, move, tk, tk + h)
                    for (j in 0 until Pose3d.N) {
                        val dx = wp[3 * j] - wm[3 * j]; val dy = wp[3 * j + 1] - wm[3 * j + 1]; val dz = wp[3 * j + 2] - wm[3 * j + 2]
                        jump = max(jump, sqrt(dx * dx + dy * dy + dz * dz))
                    }
                }
                val dt = 1.0 / 240
                var acc = 0.0; var accAt = 0.0; var accJ = 0
                var prev = omega(r, move, -dt, 0.0)
                var t = 0.0
                while (t < move.period) {
                    val w = omega(r, move, t, t + dt)
                    for (j in 0 until Pose3d.N) {
                        val dx = w[3 * j] - prev[3 * j]; val dy = w[3 * j + 1] - prev[3 * j + 1]; val dz = w[3 * j + 2] - prev[3 * j + 2]
                        val aa = sqrt(dx * dx + dy * dy + dz * dz) / dt
                        if (aa > acc) { acc = aa; accAt = t; accJ = j }
                    }
                    prev = w; t += dt
                }
                val lim = move.maxAccel
                println("m3 smooth $sx ${move.id}: pop ${"%.4f".format(pop * 1e3)} mm, velocity jump ${"%.2f".format(jump)} deg/s, max accel ${"%.0f".format(acc)} deg/s^2 at ${"%.2f".format(accAt)} s, ${KMesh.LOGICAL[accJ]} (limit ${"%.0f".format(lim)})")
                val id = "$sx ${move.id}"
                if (pop > 1e-4) fails += "$id: loop pop ${pop * 1e3} mm"
                if (gap > 1e-9) fails += "$id: skeleton vs motion joints $gap"
                if (det > 0.0) fails += "$id: not deterministic ($det)"
                if (jump > 2.0) fails += "$id: angular velocity jumps $jump deg/s at a key or the wrap"
                if (acc > lim) fails += "$id: angular acceleration $acc deg/s^2 at $accAt s"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    @Test
    fun perFramePathAllocatesNothing() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val r = Run(BodyFrameTest.load("f"))
        for (move in Moves3d.M3) {
            for (i in 0 until 1500) r.at(move, i * 0.01)
            val tid = Thread.currentThread().id
            val before = bean.getThreadAllocatedBytes(tid)
            for (i in 0 until 500) r.at(move, i * 0.0137)
            val used = bean.getThreadAllocatedBytes(tid) - before
            println("m3 allocation ${move.id}: $used bytes over 500 frames")
            assertTrue(used < 4096, "${move.id}: per-frame path allocated $used bytes")
        }
    }

    companion object {
        /** A planted region must have vertices within this of the floor when it lands. */
        const val CONTACT_Y = 0.006
        /** A vertex touches the floor within this (m): slide is measured from its touch until it lifts. */
        const val TOUCH_Y = 0.001
        val BITS = listOf("left foot", "right foot", "left ball", "right ball", "left hand", "right hand", "left knee", "right knee")
    }
}

/**
 * Body vertices inside a held dumbbell after [PosedBody.update] ([BellSdf]): any vertex more than 1 mm inside the
 * steel, a hand's more than 2 mm (skin pressed on the handle or a head). Every hand vertex counts, the holding hand's
 * too; [counts] can leave vertices out.
 */
internal object Props {
    val whoInside = HashMap<Int, Double>()
    fun inside(body: app.klabs.kinetry.core.render3d.PosedBody, mesh: KMesh, isHand: (Int) -> Boolean, counts: (Int) -> Boolean = { true }): Int {
        var n = 0
        val p = body.deformer.positions
        for (k in 0 until body.propCount) {
            for (v in 0 until mesh.vertexCount) {
                if (!counts(v)) continue
                val d = BellSdf.at(body.propM, 16 * k, p[3 * v], p[3 * v + 1], p[3 * v + 2])
                if (d < -(if (isHand(v)) 0.002 else 0.001)) { n++; if (System.getenv("H3D_DEBUG") == "1") whoInside[v] = d }
            }
        }
        return n
    }
}

/** The smallest distance (m) between the left and the right hand's vertices (a 1 cm grid; 1 m when they are far apart). */
internal object HandGap {
    fun of(p: DoubleArray, left: IntArray, right: IntArray): Double {
        val cell = 0.01
        val grid = HashMap<Long, MutableList<Int>>()
        fun key(x: Int, y: Int, z: Int) = (x.toLong() and 0xfffff) or ((y.toLong() and 0xfffff) shl 20) or ((z.toLong() and 0xfffff) shl 40)
        fun c(x: Double) = kotlin.math.floor(x / cell).toInt()
        for (v in right) grid.getOrPut(key(c(p[3 * v]), c(p[3 * v + 1]), c(p[3 * v + 2]))) { ArrayList() } += v
        var best = 1.0
        for (v in left) {
            val cx = c(p[3 * v]); val cy = c(p[3 * v + 1]); val cz = c(p[3 * v + 2])
            for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) {
                val l = grid[key(cx + dx, cy + dy, cz + dz)] ?: continue
                for (w in l) {
                    val ex = p[3 * v] - p[3 * w]; val ey = p[3 * v + 1] - p[3 * w + 1]; val ez = p[3 * v + 2] - p[3 * w + 2]
                    best = minOf(best, kotlin.math.sqrt(ex * ex + ey * ey + ez * ez))
                }
            }
        }
        return best
    }
}

/** Outer radius of the knee and the elbow (DeformationTest's measure) on a deformed mesh. */
internal object Hinges {
    private val dt = DeformationTest()
    private fun mask(mesh: KMesh, vararg segs: String): BooleanArray {
        val ids = segs.map { KMesh.SEGMENTS.indexOf(it) }.toSet()
        return BooleanArray(mesh.vertexCount) { mesh.segments[it].toInt() in ids }
    }
    fun knee(mesh: KMesh, d: BodyDeformer, s: Int): Double = dt.outerRadius(
        mesh, d, Motion3d.HIP_L + 4 * s, Motion3d.KNEE_L + 4 * s, Motion3d.ANKLE_L + 4 * s,
        mask(mesh, if (s == 0) "thigh_l" else "thigh_r", if (s == 0) "shin_l" else "shin_r"), doubleArrayOf(0.0, 0.0, 1.0),
    )
    fun elbow(mesh: KMesh, d: BodyDeformer, s: Int): Double = dt.outerRadius(
        mesh, d, Motion3d.ARM_L + 4 * s, Motion3d.ELBOW_L + 4 * s, Motion3d.WRIST_L + 4 * s,
        mask(mesh, if (s == 0) "upperarm_l" else "upperarm_r", if (s == 0) "forearm_l" else "forearm_r"), doubleArrayOf(0.0, 0.0, -1.0),
    )
}
