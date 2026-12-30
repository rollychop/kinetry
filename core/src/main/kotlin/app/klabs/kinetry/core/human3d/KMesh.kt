package app.klabs.kinetry.core.human3d

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A body file (.kmesh) or fixture that can't be read; nothing of it is used. */
class KMeshFormatException(message: String) : RuntimeException(message)

/** One bone of a .kmesh skeleton (tools/human3d/kmesh.py). Indices are bone indices, -1 for none. */
class KBone(
    val name: String,
    val parent: Int,
    /** The control (animated) bone this deformation bone follows; itself for a control bone. */
    val control: Int,
    /** The bone whose twist this bone takes a share of, or -1. */
    val twistDriver: Int,
    val twistFraction: Double,
    /** Rest (bind) position of the control joint, metres. */
    val bindX: Double, val bindY: Double, val bindZ: Double,
)

/**
 * A corrective shape (R1): a sparse delta in the half-way frame of bones [frameA] and [frameB], driven by a logical
 * joint. [deltas] are metres (already scaled), 3 per entry of [verts].
 */
class KCorrective(
    val name: String,
    val driver: String,
    /**
     * 0 = hinge (tent on the bend angle); 2 = swing, normalised Gaussian RBF on the segment direction (v3 files);
     * 1 = swing, unnormalised RBF (v2 files, human3d-v1 only).
     */
    val kind: Int,
    val frameA: Int,
    val frameB: Int,
    val lo: Double, val key: Double, val hi: Double, val hold: Boolean,
    val sigma: Double,
    /** Swing samples (3 per sample) and their coefficients. */
    val samples: DoubleArray,
    val coef: DoubleArray,
    val verts: IntArray,
    val deltas: DoubleArray,
    /**
     * Oct-encoded normals. v3: the corrected mesh's normal at the key pose in the shape's frame (R_mid(key)^T n), so
     * R_mid(pose) * n is the corrected normal near the key. v2: rest + delta (wrong frame, unused).
     */
    val normalOct: ByteArray,
)

/**
 * A decoded .kmesh body (v3, human3d-v2; v2, human3d-v1, still reads). Positions are decoded in double precision
 * exactly as kmesh.read does. Eyes and hair cards (v3) are .kmesh files of their own: the same skeleton, every vertex
 * on the head bone, segment 0, no shapes.
 */
class KMesh(
    val vertexCount: Int,
    val positions: DoubleArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    /** 4 bone indices per vertex. */
    val joints: IntArray,
    /** 4 weights per vertex (u8 / 255, summing to exactly 1 in u8). */
    val weights: DoubleArray,
    val indices: IntArray,
    /** Contact segment per vertex, an index into [SEGMENTS]. */
    val segments: ByteArray,
    /** Contact weight per vertex, 0..1. */
    val contactWeight: DoubleArray,
    val bones: List<KBone>,
    /** Logical joint name -> bone index, in file order (poses.NAMES). */
    val logical: List<Pair<String, Int>>,
    /** Contact constants by [CONTACT_FIELDS] name. */
    val contact: Map<String, Double>,
    val correctives: List<KCorrective>,
    val boundsMin: DoubleArray,
    val boundsMax: DoubleArray,
    /** File format version (2 or 3). */
    val version: Int = VERSION,
) {
    val triangleCount get() = indices.size / 3

    fun logicalBone(name: String): Int =
        logical.firstOrNull { it.first == name }?.second ?: throw KMeshFormatException("no logical joint $name")

    companion object {
        const val VERSION = 3
        /** Versions [read] accepts: 3 (human3d-v2) and 2 (human3d-v1). */
        val READ_VERSIONS = setOf(2, 3)
        val SEGMENTS = listOf("", "torso", "thigh_l", "thigh_r", "shin_l", "shin_r", "upperarm_l", "upperarm_r", "forearm_l", "forearm_r")
        val CONTACT_FIELDS = listOf(
            "soft", "margin", "arm_plane", "hip_torso_radius", "hinge_in0", "hinge_in1", "hinge_fade0_deg",
            "hinge_fade1_deg", "armpit_fade0_deg", "armpit_fade1_deg", "armpit_along0", "armpit_along1",
            "armpit_along2", "armpit_along3", "armpit_across0", "armpit_across1", "hip_mid0", "hip_mid1",
            "hip_fade", "seam0", "seam1", "lateral0", "lateral1", "arm_radius_l", "arm_radius_r",
            // v3: the contact push smoothed over the mesh's edges this many rounds, then a second pass
            "smooth_rounds", "smooth_lambda",
        )
        /** v2 files store the first 25 fields; their smooth_rounds reads as 0 (one pass). */
        const val CONTACT_FIELDS_V2 = 25

        /** The 22 logical joints every body must name (poses.NAMES). */
        val LOGICAL = listOf(
            "pelvis", "spine1", "spine2", "spine3", "neck", "head",
            "clav_l", "arm_l", "elbow_l", "wrist_l", "clav_r", "arm_r", "elbow_r", "wrist_r",
            "hip_l", "knee_l", "ankle_l", "toe_l", "hip_r", "knee_r", "ankle_r", "toe_r",
        )
        private val DRIVERS = setOf("knee_l", "knee_r", "elbow_l", "elbow_r", "hip_l", "hip_r", "arm_l", "arm_r")
        private const val MAX_BYTES = 16 shl 20

        /**
         * Reads a whole .kmesh, checking every count, index and offset before use: a bad or cut file throws
         * [KMeshFormatException] and never an index or buffer error.
         */
        fun read(bytes: ByteArray): KMesh {
            try {
                return parse(bytes)
            } catch (e: KMeshFormatException) {
                throw e
            } catch (e: RuntimeException) {
                // Defence in depth: any other failure is still a format error.
                throw KMeshFormatException("kmesh: ${e.javaClass.simpleName}: ${e.message}")
            }
        }

        private fun parse(bytes: ByteArray): KMesh {
            if (bytes.size > MAX_BYTES) fail("file too large (${bytes.size} B)")
            val c = Cursor(bytes)
            if (bytes.size < 8) fail("too short")
            if (c.tag() != "KMSH") fail("not a kmesh")
            if (bytes[bytes.size - 4] != 'K'.code.toByte() || bytes[bytes.size - 3] != 'E'.code.toByte() ||
                bytes[bytes.size - 2] != 'N'.code.toByte() || bytes[bytes.size - 1] != 'D'.code.toByte()
            ) fail("no KEND trailer")
            val version = c.u16()
            if (version !in READ_VERSIONS) fail("kmesh version $version, want one of $READ_VERSIONS")
            if (c.u16() != 0) fail("flags")
            val v = c.u32()
            val iCount = c.u32()
            val nb = c.u16()
            val nc = c.u16()
            if (v <= 0 || v > 65535) fail("vertex count $v")
            if (iCount <= 0 || iCount % 3 != 0 || iCount > 3 * 200_000) fail("index count $iCount")
            if (nb <= 0 || nb > 255) fail("bone count $nb")
            if (nc > 512) fail("corrective count $nc")
            val lo = DoubleArray(3) { c.f32().toDouble() }
            val hi = DoubleArray(3) { c.f32().toDouble() }
            for (k in 0 until 3) if (!lo[k].isFinite() || !hi[k].isFinite() || hi[k] < lo[k]) fail("bad bounds")
            c.need(v.toLong() * 20)
            val pos = DoubleArray(3 * v)
            val nrm = FloatArray(3 * v)
            val uv = FloatArray(2 * v)
            val jnt = IntArray(4 * v)
            val wts = DoubleArray(4 * v)
            for (i in 0 until v) {
                for (k in 0 until 3) pos[3 * i + k] = (c.i16() + 32768.0) / 65535.0 * (hi[k] - lo[k]) + lo[k]
                octDecode(c.i8(), c.i8(), nrm, 3 * i)
                uv[2 * i] = c.u16() / 65535f
                uv[2 * i + 1] = c.u16() / 65535f
                for (k in 0 until 4) {
                    val j = c.u8()
                    if (j >= nb) fail("vertex $i joint $j out of range")
                    jnt[4 * i + k] = j
                }
                var sum = 0
                for (k in 0 until 4) {
                    val w = c.u8()
                    sum += w
                    wts[4 * i + k] = w / 255.0
                }
                if (sum != 255) fail("vertex $i weights sum to $sum")
            }
            c.need(iCount.toLong() * 2)
            val idx = IntArray(iCount)
            for (i in 0 until iCount) {
                val x = c.u16()
                if (x >= v) fail("index $x out of range")
                idx[i] = x
            }
            c.need(v.toLong() * 2)
            val segs = ByteArray(v)
            for (i in 0 until v) {
                val s = c.u8()
                if (s >= SEGMENTS.size) fail("vertex $i segment $s")
                segs[i] = s.toByte()
            }
            val cw = DoubleArray(v) { c.u8() / 255.0 }
            val bones = ArrayList<KBone>(nb)
            for (b in 0 until nb) {
                val name = c.str()
                val parent = c.i16()
                val control = c.i16()
                val td = c.i16()
                val tf = c.f32().toDouble()
                val x = c.f32().toDouble(); val y = c.f32().toDouble(); val z = c.f32().toDouble()
                if (parent < -1 || parent >= b) fail("bone $b parent $parent (parents must come first)")
                if (control !in 0 until nb) fail("bone $b control $control")
                if (td < -1 || td >= nb) fail("bone $b twist driver $td")
                if (!tf.isFinite() || tf < 0 || tf > 1) fail("bone $b twist fraction $tf")
                if (!x.isFinite() || !y.isFinite() || !z.isFinite()) fail("bone $b bind")
                bones += KBone(name, parent, control, td, tf, x, y, z)
            }
            for ((b, bone) in bones.withIndex()) {
                val ctl = bones[bone.control]
                if (ctl.control != bone.control) fail("bone $b control ${bone.control} is not a control bone")
                if (bone.twistDriver >= 0 && bones[bone.twistDriver].control != bone.twistDriver) fail("bone $b twist driver is not a control bone")
            }
            val nl = c.u8()
            val logical = ArrayList<Pair<String, Int>>(nl)
            for (i in 0 until nl) {
                val name = c.str()
                val bone = c.i16()
                if (bone !in 0 until nb) fail("logical $name bone $bone")
                if (bones[bone].control != bone) fail("logical $name is not a control bone")
                logical += name to bone
            }
            val names = logical.map { it.first }
            if (names.toSet().size != names.size) fail("duplicate logical joint")
            for (n in LOGICAL) if (n !in names) fail("logical joint $n missing")
            val nf = c.u8()
            val wantNf = if (version == 2) CONTACT_FIELDS_V2 else CONTACT_FIELDS.size
            if (nf != wantNf) fail("contact field count $nf")
            val contact = LinkedHashMap<String, Double>()
            for (f in CONTACT_FIELDS.take(nf)) {
                val x = c.f32().toDouble()
                if (!x.isFinite()) fail("contact $f")
                contact[f] = x
            }
            if (version == 2) { contact["smooth_rounds"] = 0.0; contact["smooth_lambda"] = 0.0 }
            val rounds = contact.getValue("smooth_rounds")
            if (rounds < 0 || rounds > 16 || rounds != Math.rint(rounds)) fail("contact smooth_rounds $rounds")
            if (contact.getValue("smooth_lambda") !in 0.0..1.0) fail("contact smooth_lambda")
            val cors = ArrayList<KCorrective>(nc)
            for (i in 0 until nc) {
                val name = c.str()
                val driver = c.str()
                if (driver !in DRIVERS) fail("corrective $name driver $driver")
                val kind = c.u8()
                val fa = c.i16()
                val fb = c.i16()
                val scale = c.f32().toDouble()
                if (fa !in 0 until nb || fb !in 0 until nb) fail("corrective $name frame bones")
                if (!scale.isFinite() || scale <= 0 || scale > 1) fail("corrective $name scale $scale")
                var lo2 = 0.0; var key = 0.0; var hi2 = 0.0; var hold = false; var sigma = 0.0
                var samples = DoubleArray(0); var coef = DoubleArray(0)
                when (kind) {
                    0 -> {
                        if (!driver.startsWith("knee") && !driver.startsWith("elbow")) fail("hinge $name on $driver")
                        lo2 = c.f32().toDouble(); key = c.f32().toDouble(); hi2 = c.f32().toDouble()
                        val h = c.u8()
                        if (h > 1) fail("corrective $name hold $h")
                        hold = h == 1
                        if (!lo2.isFinite() || !key.isFinite() || !hi2.isFinite()) fail("corrective $name ramp")
                        if (!hold && hi2 <= key) fail("corrective $name ramp hi <= key")
                    }
                    1, 2 -> {
                        if (kind != (if (version == 2) 1 else 2)) fail("corrective $name kind $kind in a v$version file")
                        if (!driver.startsWith("hip") && !driver.startsWith("arm")) fail("swing $name on $driver")
                        sigma = c.f32().toDouble()
                        val ns = c.u8()
                        if (!sigma.isFinite() || sigma <= 0) fail("corrective $name sigma")
                        if (ns == 0) fail("corrective $name has no samples")
                        samples = DoubleArray(3 * ns) { c.f32().toDouble() }
                        coef = DoubleArray(ns) { c.f32().toDouble() }
                        if (samples.any { !it.isFinite() } || coef.any { !it.isFinite() }) fail("corrective $name samples")
                    }
                    else -> fail("corrective $name kind $kind")
                }
                val n = c.u32()
                if (n < 0 || n > v) fail("corrective $name count $n")
                c.need(n.toLong() * 10)
                val verts = IntArray(n)
                for (k in 0 until n) {
                    val x = c.u16()
                    if (x >= v || (k > 0 && x <= verts[k - 1])) fail("corrective $name vertices not ascending/in range")
                    verts[k] = x
                }
                val d = DoubleArray(3 * n) { c.i16() * scale }
                val oct = ByteArray(2 * n) { c.i8().toByte() }
                cors += KCorrective(name, driver, kind, fa, fb, lo2, key, hi2, hold, sigma, samples, coef, verts, d, oct)
            }
            if (c.tag() != "KEND") fail("no KEND after the correctives")
            if (c.pos != bytes.size) fail("trailing bytes")
            return KMesh(v, pos, nrm, uv, jnt, wts, idx, segs, cw, bones, logical, contact, cors, lo, hi, version)
        }

        internal fun octDecode(ex: Int, ey: Int, out: FloatArray, o: Int) {
            var x = ex / 127.0
            var y = ey / 127.0
            val z = 1 - Math.abs(x) - Math.abs(y)
            val t = maxOf(-z, 0.0)
            x -= (if (x + (if (x == 0.0) 1.0 else 0.0) > 0) 1.0 else -1.0) * t
            y -= (if (y + (if (y == 0.0) 1.0 else 0.0) > 0) 1.0 else -1.0) * t
            val n = Math.sqrt(x * x + y * y + z * z)
            out[o] = (x / n).toFloat(); out[o + 1] = (y / n).toFloat(); out[o + 2] = (z / n).toFloat()
        }

        private fun fail(msg: String): Nothing = throw KMeshFormatException("kmesh: $msg")
    }

    /** Bounds-checked little-endian reader. */
    internal class Cursor(private val b: ByteArray) {
        private val bb: ByteBuffer = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
            private set

        fun need(n: Long) {
            if (n < 0 || pos + n > b.size) throw KMeshFormatException("kmesh: truncated at $pos (need $n)")
        }

        fun u8(): Int { need(1); return b[pos++].toInt() and 0xff }
        fun i8(): Int { need(1); return b[pos++].toInt() }
        fun u16(): Int { need(2); val x = bb.getShort(pos).toInt() and 0xffff; pos += 2; return x }
        fun i16(): Int { need(2); val x = bb.getShort(pos).toInt(); pos += 2; return x }
        fun u32(): Int {
            need(4)
            val x = bb.getInt(pos).toLong() and 0xffffffffL
            pos += 4
            if (x > Int.MAX_VALUE) throw KMeshFormatException("kmesh: count $x too large")
            return x.toInt()
        }
        fun f32(): Float { need(4); val x = bb.getFloat(pos); pos += 4; return x }
        fun tag(): String { need(4); val s = String(b, pos, 4, Charsets.US_ASCII); pos += 4; return s }
        fun str(): String {
            val n = u8()
            need(n.toLong())
            val s = String(b, pos, n, Charsets.UTF_8)
            pos += n
            return s
        }
    }
}
