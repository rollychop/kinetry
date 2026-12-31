package app.klabs.kinetry.core.human3d

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.atan2
import kotlin.math.max

/**
 * What the motion layer needs to know about a body, read from its .kmesh: the skeleton, the rest logical joints,
 * the standing height and each foot's sole outline (convex, on the floor, in rest coordinates). Small enough to
 * keep as a test fixture (core/src/test/resources/human3d/frame-*.json), so motion tests run without the packs.
 */
@Serializable
class BodyFrame(
    /** "f" or "m": picks the segment-mass table (de Leva 1996). */
    val sex: String,
    val heightM: Double,
    val bones: List<BoneSpec>,
    /** Logical joint name -> bone, in [KMesh.LOGICAL] order. */
    val logicalBones: List<Int>,
    /** Sole outline (x, z pairs, counter-clockwise seen from above) of the left and right foot at rest. */
    val soleL: List<Double>,
    val soleR: List<Double>,
    /** Lowest point of each foot's sole at rest (the bodies are not exactly symmetric). */
    val soleYL: Double,
    val soleYR: Double,
    /**
     * Each hand at rest (M3: planted hands, held props), 11 values: the finger axis (unit, wrist toward the
     * fingertips; the whole hand's long axis, thumb included), the palm's normal (unit, out of the palm), how far the
     * hand's palm side reaches from the wrist joint along that normal (curled fingertips and thumb included), the
     * hand's length from the wrist joint; then the palm's own surface at its middle (along the normal), and the
     * fingers' centreline across the hand (along axis x normal): its offset at [Motion3d.PALM_AT] of the length and
     * its slope per metre along the axis (the fingers' real direction is axis + slope (axis x normal)). Old fixtures
     * have the first 8 or none.
     */
    val handL: List<Double> = emptyList(),
    val handR: List<Double> = emptyList(),
    /**
     * The kneecaps' support profile for kneeling (knees bent 90 deg): for line angles 0, 5 ... 60 deg, how far the
     * knees' surface reaches from the knee joint in the thigh's rest direction (0, -sin a, cos a) (both knees' mean;
     * smoothed). Empty in old fixtures.
     */
    val kneeProfile: List<Double> = emptyList(),
    /**
     * The foot's depth for walking: for pitches -80, -77.5 ... +35 deg (toe up +), how far the rigid foot's lowest
     * point lies below the ankle joint with the foot turned by that pitch about it (both feet's mean). The heel rocker
     * (pitch > 0) and the swing foot's clearance use it. Empty in old fixtures.
     */
    val footProfile: List<Double> = emptyList(),
) {
    @Serializable
    class BoneSpec(
        val name: String, val parent: Int, val control: Int, val twistDriver: Int, val twistFraction: Double,
        val bind: List<Double>,
    )

    /** The body's mesh when made from it ([of]; not in the fixtures): the floor moves rest their skin on the floor. */
    @kotlinx.serialization.Transient
    var mesh: KMesh? = null

    fun skeleton(): Skeleton = Skeleton(
        bones.map { KBone(it.name, it.parent, it.control, it.twistDriver, it.twistFraction, it.bind[0], it.bind[1], it.bind[2]) },
        KMesh.LOGICAL.mapIndexed { i, n -> n to logicalBones[i] },
    )

    /** Rest position of a logical joint. */
    fun rest(joint: Int, out: DoubleArray, o: Int) {
        val b = bones[logicalBones[joint]].bind
        out[o] = b[0]; out[o + 1] = b[1]; out[o + 2] = b[2]
    }

    fun toJson(): String = JSON.encodeToString(serializer(), this)

    /**
     * A mirror-symmetric copy (left and right joints averaged, the left sole mirrored to the right): the motion
     * layer's own symmetry is checked on it, apart from a real body's small left/right differences.
     */
    fun symmetrized(): BodyFrame {
        val byName = bones.withIndex().associate { it.value.name to it.index }
        fun mirror(n: String) = when {
            n.startsWith("left_") -> "right_" + n.removePrefix("left_")
            n.startsWith("right_") -> "left_" + n.removePrefix("right_")
            else -> n
        }
        val newBind = bones.map { b ->
            val m = bones[byName[mirror(b.name)] ?: error("no mirror of ${b.name}")].bind
            val sx = if (mirror(b.name) == b.name) 0.0 else (kotlin.math.abs(b.bind[0]) + kotlin.math.abs(m[0])) / 2 * kotlin.math.sign(b.bind[0])
            listOf(sx, (b.bind[1] + m[1]) / 2, (b.bind[2] + m[2]) / 2)
        }
        val nb = bones.mapIndexed { i, b -> BoneSpec(b.name, b.parent, b.control, b.twistDriver, b.twistFraction, newBind[b.control]) }
        val mirrored = soleL.chunked(2).map { (x, z) -> listOf(-x, z) }.asReversed().flatten()
        val y = (soleYL + soleYR) / 2
        // mirrored: axis and normal flip x; axis x normal flips with the mirror, so the centreline's offset and slope flip sign
        val hr = if (handL.size >= 8) listOf(-handL[0], handL[1], handL[2], -handL[3], handL[4], handL[5], handL[6], handL[7]) +
            (if (handL.size >= 11) listOf(handL[8], -handL[9], -handL[10]) else emptyList()) else handR
        return BodyFrame(sex, heightM, nb, logicalBones, soleL, mirrored, y, y, handL, hr, kneeProfile, footProfile)
    }

    companion object {
        private val JSON = Json { prettyPrint = false }
        fun fromJson(s: String): BodyFrame = JSON.decodeFromString(serializer(), s)

        /** [footProfile]'s first pitch and step (degrees) and its last index. */
        const val FOOT_FROM = -80.0
        const val FOOT_STEP = 2.5
        const val FOOT_STEPS = 46
        /** Sole vertices: dominant bone is the foot or toe and the vertex is within this of the floor. */
        const val SOLE_HEIGHT = 0.012

        fun of(mesh: KMesh, sex: String): BodyFrame {
            val v = mesh.vertexCount
            var minY = Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
            for (i in 0 until v) { minY = minOf(minY, mesh.positions[3 * i + 1]); maxY = max(maxY, mesh.positions[3 * i + 1]) }
            fun footBones(side: String) = setOf(mesh.logicalBone("ankle_$side"), mesh.logicalBone("toe_$side"))
            fun dominant(i: Int): Int {
                var best = 0; var bw = -1.0
                for (k in 0 until 4) if (mesh.weights[4 * i + k] > bw) { bw = mesh.weights[4 * i + k]; best = mesh.joints[4 * i + k] }
                return best
            }
            val soleY = DoubleArray(2)
            val soles = listOf("l", "r").mapIndexed { si, side ->
                val fb = footBones(side)
                val foot = (0 until v).filter { dominant(it) in fb }
                if (foot.isEmpty()) throw KMeshFormatException("body frame: no foot $side")
                val y0 = foot.minOf { mesh.positions[3 * it + 1] }
                soleY[si] = y0
                val pts = ArrayList<DoubleArray>()
                for (i in foot) {
                    if (mesh.positions[3 * i + 1] > y0 + SOLE_HEIGHT) continue
                    pts += doubleArrayOf(mesh.positions[3 * i], mesh.positions[3 * i + 2])
                }
                if (pts.size < 3) throw KMeshFormatException("body frame: no sole found for foot $side")
                hull(pts).flatMap { listOf(it[0], it[1]) }
            }
            val hands = listOf("l", "r").map { side -> hand(mesh, side, ::dominant) }
            // kneecap profile, measured on the deformed mesh with both knees bent 90 deg (the kneeling pose: thighs in
            // their rest direction, shins turned straight back): the support distance in each direction
            val kneel = Pose3d()
            val rx90 = DoubleArray(9).also { H3.rodrigues(1.0, 0.0, 0.0, Math.PI / 2, it, 0) }
            kneel.set(Pose3d.index("knee_l"), rx90); kneel.set(Pose3d.index("knee_r"), rx90)
            val def = BodyDeformer(mesh)
            def.deform(kneel, DoubleArray(12 * mesh.bones.size))
            val kp = def.positions
            val raw = (0..12).map { step ->
                val a = Math.toRadians(5.0 * step)
                val dy = -kotlin.math.sin(a); val dz = kotlin.math.cos(a)
                listOf("knee_l", "knee_r").map { name ->
                    val j = Pose3d.index(name)
                    val jx = def.joints[3 * j]; val jy = def.joints[3 * j + 1]; val jz = def.joints[3 * j + 2]
                    var best = 0.0
                    for (i in 0 until v) {
                        val ex = kp[3 * i] - jx; val ey = kp[3 * i + 1] - jy; val ez = kp[3 * i + 2] - jz
                        if (ex * ex + ey * ey + ez * ez > 0.12 * 0.12) continue
                        best = max(best, ey * dy + ez * dz)
                    }
                    best
                }.average()
            }
            // a light 1-2-1 smoothing across the angles against facets (never below the plain support: no dipping)
            val kneeProfile = raw.indices.map { i -> max(raw[i], (raw[maxOf(i - 1, 0)] + 2 * raw[i] + raw[minOf(i + 1, raw.size - 1)]) / 4) }
            val footProfile = (0..FOOT_STEPS).map { step ->
                val a = Math.toRadians(FOOT_FROM + FOOT_STEP * step)
                listOf("l", "r").map { side ->
                    val ab = mesh.logicalBone("ankle_$side"); val tb = mesh.logicalBone("toe_$side")
                    val an = mesh.bones[ab]
                    var depth = 0.0
                    for (i in 0 until v) {
                        val d = dominant(i)
                        if (d != ab && d != tb) continue
                        val ey = mesh.positions[3 * i + 1] - an.bindY; val ez = mesh.positions[3 * i + 2] - an.bindZ
                        // toe up by a about +X through the ankle: y' = y cos a + z sin a
                        depth = max(depth, -(ey * kotlin.math.cos(a) + ez * kotlin.math.sin(a)))
                    }
                    depth
                }.average()
            }
            return BodyFrame(
                sex, maxY - minY,
                mesh.bones.map { BoneSpec(it.name, it.parent, it.control, it.twistDriver, it.twistFraction, listOf(it.bindX, it.bindY, it.bindZ)) },
                KMesh.LOGICAL.map { mesh.logicalBone(it) }, soles[0], soles[1], soleY[0], soleY[1], hands[0], hands[1], kneeProfile, footProfile,
            ).also { it.mesh = mesh }
        }

        /** A hand's rest axes from its vertices (dominant bone = the hand): PCA, signs from the forearm and the curl. */
        private fun hand(mesh: KMesh, side: String, dominant: (Int) -> Int): List<Double> {
            val hb = mesh.logicalBone("wrist_$side"); val eb = mesh.logicalBone("elbow_$side")
            val w = mesh.bones[hb]; val e = mesh.bones[eb]
            val p = mesh.positions
            val idx = (0 until mesh.vertexCount).filter { dominant(it) == hb }
            if (idx.size < 20) throw KMeshFormatException("body frame: no hand $side")
            val c = DoubleArray(3)
            for (i in idx) for (k in 0 until 3) c[k] += p[3 * i + k] / idx.size
            val cov = DoubleArray(9)
            for (i in idx) for (a in 0 until 3) for (b in 0 until 3) cov[3 * a + b] += (p[3 * i + a] - c[a]) * (p[3 * i + b] - c[b])
            val vec = DoubleArray(9); val ev = DoubleArray(3)
            eigenSym3(cov, ev, vec)
            val order = (0 until 3).sortedByDescending { ev[it] }
            val ax = DoubleArray(3) { vec[3 * it + order[0]] }; val nx = DoubleArray(3) { vec[3 * it + order[2]] }
            // fingers point away from the elbow
            if (ax[0] * (w.bindX - e.bindX) + ax[1] * (w.bindY - e.bindY) + ax[2] * (w.bindZ - e.bindZ) < 0) for (k in 0 until 3) ax[k] = -ax[k]
            fun along(i: Int) = (p[3 * i] - w.bindX) * ax[0] + (p[3 * i + 1] - w.bindY) * ax[1] + (p[3 * i + 2] - w.bindZ) * ax[2]
            val len = idx.maxOf { along(it) }
            // relaxed fingers curl toward the palm: the fingertips' third sits on the palm side of the hand's middle
            var curl = 0.0
            for (i in idx) if (along(i) > 0.7 * len) curl += (p[3 * i] - c[0]) * nx[0] + (p[3 * i + 1] - c[1]) * nx[1] + (p[3 * i + 2] - c[2]) * nx[2]
            if (curl < 0) for (k in 0 until 3) nx[k] = -nx[k]
            fun normal(i: Int) = (p[3 * i] - w.bindX) * nx[0] + (p[3 * i + 1] - w.bindY) * nx[1] + (p[3 * i + 2] - w.bindZ) * nx[2]
            var drop = 0.0
            for (i in idx) drop = max(drop, normal(i))
            // the palm's own surface at its middle (between the thumb's base and the knuckles)
            var palmN = 0.0
            for (i in idx) { val a = along(i); if (a >= 0.40 * len && a <= 0.55 * len) palmN = max(palmN, normal(i)) }
            // the fingers' centreline across the hand: the middle of their width in 4 slices, fitted by a line
            val bx = doubleArrayOf(ax[1] * nx[2] - ax[2] * nx[1], ax[2] * nx[0] - ax[0] * nx[2], ax[0] * nx[1] - ax[1] * nx[0])
            fun across(i: Int) = (p[3 * i] - w.bindX) * bx[0] + (p[3 * i + 1] - w.bindY) * bx[1] + (p[3 * i + 2] - w.bindZ) * bx[2]
            var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0; var nPts = 0
            for (k in 0 until 4) {
                val lo = (0.55 + 0.1 * k) * len; val hi = lo + 0.1 * len
                var mn = 1e9; var mx = -1e9
                for (i in idx) { val a = along(i); if (a >= lo && a < hi) { val c = across(i); mn = minOf(mn, c); mx = max(mx, c) } }
                if (mn > mx) continue
                val x = (lo + hi) / 2; val y = (mn + mx) / 2
                sx += x; sy += y; sxx += x * x; sxy += x * y; nPts++
            }
            val slope = if (nPts >= 2) (nPts * sxy - sx * sy) / (nPts * sxx - sx * sx) else 0.0
            val offset = if (nPts >= 2) (sy - slope * sx) / nPts + slope * Motion3d.PALM_AT * len else 0.0
            return listOf(ax[0], ax[1], ax[2], nx[0], ny(nx), nx[2], drop, len, palmN, offset, slope)
        }

        private fun ny(n: DoubleArray) = n[1]

        /** Eigen decomposition of a symmetric 3x3 (row-major) by Jacobi rotations: values, vectors as columns. */
        internal fun eigenSym3(m: DoubleArray, values: DoubleArray, vectors: DoubleArray) {
            val a = m.copyOf()
            for (i in 0 until 9) vectors[i] = if (i % 4 == 0) 1.0 else 0.0
            repeat(50) {
                var p = 0; var q = 1
                if (kotlin.math.abs(a[2]) > kotlin.math.abs(a[3 * p + q])) { p = 0; q = 2 }
                if (kotlin.math.abs(a[5]) > kotlin.math.abs(a[3 * p + q])) { p = 1; q = 2 }
                val apq = a[3 * p + q]
                if (kotlin.math.abs(apq) < 1e-15) return@repeat
                val theta = (a[3 * q + q] - a[3 * p + p]) / (2 * apq)
                val t = kotlin.math.sign(theta).let { sg -> (if (sg == 0.0) 1.0 else sg) / (kotlin.math.abs(theta) + kotlin.math.sqrt(theta * theta + 1)) }
                val cs = 1 / kotlin.math.sqrt(t * t + 1); val sn = t * cs
                for (k in 0 until 3) {
                    val akp = a[3 * k + p]; val akq = a[3 * k + q]
                    a[3 * k + p] = cs * akp - sn * akq; a[3 * k + q] = sn * akp + cs * akq
                }
                for (k in 0 until 3) {
                    val apk = a[3 * p + k]; val aqk = a[3 * q + k]
                    a[3 * p + k] = cs * apk - sn * aqk; a[3 * q + k] = sn * apk + cs * aqk
                }
                for (k in 0 until 3) {
                    val vkp = vectors[3 * k + p]; val vkq = vectors[3 * k + q]
                    vectors[3 * k + p] = cs * vkp - sn * vkq; vectors[3 * k + q] = sn * vkp + cs * vkq
                }
            }
            for (i in 0 until 3) values[i] = a[4 * i]
        }

        /** Convex hull (monotone chain), counter-clockwise in (x, z) seen from above (+Y). */
        internal fun hull(points: List<DoubleArray>): List<DoubleArray> {
            val p = points.sortedWith(compareBy<DoubleArray>({ it[0] }, { it[1] }))
            fun cross(o: DoubleArray, a: DoubleArray, b: DoubleArray) = (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])
            val lower = ArrayList<DoubleArray>()
            for (q in p) { while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), q) <= 0) lower.removeAt(lower.size - 1); lower += q }
            val upper = ArrayList<DoubleArray>()
            for (q in p.asReversed()) { while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), q) <= 0) upper.removeAt(upper.size - 1); upper += q }
            lower.removeAt(lower.size - 1); upper.removeAt(upper.size - 1)
            val h = lower + upper
            // the monotone chain in (x, z) is counter-clockwise for a right-handed (x, z) plane; seen from +Y with
            // x right and z down the screen that is clockwise, so keep the orientation explicit for callers:
            return if (signedArea(h) >= 0) h else h.asReversed()
        }

        internal fun signedArea(h: List<DoubleArray>): Double {
            var a = 0.0
            for (i in h.indices) { val p = h[i]; val q = h[(i + 1) % h.size]; a += p[0] * q[1] - q[0] * p[1] }
            return a / 2
        }

        /** Rest toe-out of a foot (radians, outward positive): its sole's long axis from +Z. */
        internal fun footAngle(ankleX: Double, ankleZ: Double, toeX: Double, toeZ: Double, side: Int): Double =
            atan2((if (side == 0) 1.0 else -1.0) * (toeX - ankleX), toeZ - ankleZ)
    }
}
