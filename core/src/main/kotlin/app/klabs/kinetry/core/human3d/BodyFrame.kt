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
) {
    @Serializable
    class BoneSpec(
        val name: String, val parent: Int, val control: Int, val twistDriver: Int, val twistFraction: Double,
        val bind: List<Double>,
    )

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
        return BodyFrame(sex, heightM, nb, logicalBones, soleL, mirrored, y, y)
    }

    companion object {
        private val JSON = Json { prettyPrint = false }
        fun fromJson(s: String): BodyFrame = JSON.decodeFromString(serializer(), s)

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
            return BodyFrame(
                sex, maxY - minY,
                mesh.bones.map { BoneSpec(it.name, it.parent, it.control, it.twistDriver, it.twistFraction, listOf(it.bindX, it.bindY, it.bindZ)) },
                KMesh.LOGICAL.map { mesh.logicalBone(it) }, soles[0], soles[1], soleY[0], soleY[1],
            )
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
