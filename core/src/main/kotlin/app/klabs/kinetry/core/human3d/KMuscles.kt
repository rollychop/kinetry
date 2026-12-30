package app.klabs.kinetry.core.human3d

/**
 * A decoded .kmus file (tools/human3d/kmus.py): the muscles and bones of one body LOD, bound to that LOD's skin (M4).
 * The file comes from the downloaded muscles pack (CC BY-SA 4.0 data, never in the APK); this reader is ours.
 * Positions are in the body's rest (bind) space; each vertex is skinned with its own 4 weights and follows the skin's
 * pose-dependent offsets at its anchor triangle ([MuscleDeformer]).
 */
class KMuscles(
    val vertexCount: Int,
    val positions: DoubleArray,
    val normals: FloatArray,
    val joints: IntArray,
    val weights: DoubleArray,
    /** 3 skin vertices per vertex. */
    val anchor: IntArray,
    /** 3 barycentrics per vertex (u8 / 255, the third = 1 - both). */
    val bary: DoubleArray,
    /** 0..1: how much of the skin's offset (correctives, contact) the vertex takes; 0 = rigid bone. */
    val transfer: DoubleArray,
    /** Bind-pose depth under the anchor, metres. */
    val depth: DoubleArray,
    /** Group index per vertex, into [groups]. */
    val group: ByteArray,
    /** Bits 0-1 side (0 mid, 1 left, 2 right), bit 2 bone, bit 3 fill. */
    val flags: ByteArray,
    /** sRGB colour, 3 per vertex (0..255): the muscle / tendon / bone tint with its baked occlusion. */
    val colour: ByteArray,
    val indices: IntArray,
    /** Group keys (e.g. "gluteus_maximus") and their kind ('m' muscle, 'b' bone, 'f' fill). */
    val groups: List<String>,
    val kinds: List<Char>,
    /** The skin it is bound to: its vertex count and the SHA-256 of its .kmesh (hex). */
    val skinVertexCount: Int,
    val skinSha256: String,
    val boneCount: Int,
) {
    val triangleCount get() = indices.size / 3

    fun side(i: Int) = flags[i].toInt() and 3
    fun isBone(i: Int) = flags[i].toInt() and 4 != 0
    /** How many structures lie over vertex [i] in the source (0..3); the renderer pushes it back by that many steps. */
    fun layer(i: Int) = (flags[i].toInt() shr 4) and 3

    /** Throws [KMeshFormatException] unless this file was bound to [skin] (same vertex and bone counts). */
    fun checkSkin(skin: KMesh) {
        if (skin.vertexCount != skinVertexCount) throw KMeshFormatException("kmus: bound to a skin of $skinVertexCount vertices, not ${skin.vertexCount}")
        if (skin.bones.size != boneCount) throw KMeshFormatException("kmus: bound to $boneCount bones, not ${skin.bones.size}")
    }

    companion object {
        const val VERSION = 1
        /** Depth units of the file, metres. */
        const val DEPTH_UNIT = 0.00025
        private const val MAX_BYTES = 8 shl 20
        /** The most groups a pack may have: the muscles shader's highlight table holds this many (S6). */
        val MAX_GROUPS = 4 * app.klabs.kinetry.core.render3d.Shaders.MUSCLE_SLOTS

        fun read(bytes: ByteArray): KMuscles {
            try {
                return parse(bytes)
            } catch (e: KMeshFormatException) {
                throw e
            } catch (e: RuntimeException) {
                throw KMeshFormatException("kmus: ${e.javaClass.simpleName}: ${e.message}")
            }
        }

        private fun parse(bytes: ByteArray): KMuscles {
            if (bytes.size > MAX_BYTES) fail("file too large (${bytes.size} B)")
            if (bytes.size < 8) fail("too short")
            val c = KMesh.Cursor(bytes)
            if (c.tag() != "KMUS") fail("not a kmus")
            if (String(bytes, bytes.size - 4, 4, Charsets.US_ASCII) != "KEND") fail("no KEND trailer")
            val version = c.u16()
            if (version != VERSION) fail("kmus version $version")
            if (c.u16() != 0) fail("flags")
            val v = c.u32()
            val iCount = c.u32()
            val ng = c.u16()
            val nb = c.u16()
            val skinV = c.u32()
            if (v <= 0 || v > 65535) fail("vertex count $v")
            if (iCount <= 0 || iCount % 3 != 0 || iCount > 3 * 200_000) fail("index count $iCount")
            if (ng <= 0 || ng > MAX_GROUPS) fail("group count $ng (the shader holds $MAX_GROUPS)")
            if (nb <= 0 || nb > 255) fail("bone count $nb")
            if (skinV <= 0 || skinV > 65535) fail("skin vertex count $skinV")
            c.need(32)
            val sha = StringBuilder()
            repeat(32) { sha.append("%02x".format(c.u8())) }
            val lo = DoubleArray(3) { c.f32().toDouble() }
            val hi = DoubleArray(3) { c.f32().toDouble() }
            for (k in 0 until 3) if (!lo[k].isFinite() || !hi[k].isFinite() || hi[k] < lo[k]) fail("bad bounds")
            c.need(v.toLong() * 31)
            val pos = DoubleArray(3 * v); val nrm = FloatArray(3 * v)
            val jnt = IntArray(4 * v); val wts = DoubleArray(4 * v)
            val anc = IntArray(3 * v); val bar = DoubleArray(3 * v)
            val tr = DoubleArray(v); val dep = DoubleArray(v)
            val grp = ByteArray(v); val flg = ByteArray(v); val col = ByteArray(3 * v)
            for (i in 0 until v) {
                for (k in 0 until 3) pos[3 * i + k] = (c.i16() + 32768.0) / 65535.0 * (hi[k] - lo[k]) + lo[k]
                KMesh.octDecode(c.i8(), c.i8(), nrm, 3 * i)
                for (k in 0 until 4) {
                    val j = c.u8()
                    if (j >= nb) fail("vertex $i joint $j out of range")
                    jnt[4 * i + k] = j
                }
                var sum = 0
                for (k in 0 until 4) { val w = c.u8(); sum += w; wts[4 * i + k] = w / 255.0 }
                if (sum != 255) fail("vertex $i weights sum to $sum")
                for (k in 0 until 3) {
                    val a = c.u16()
                    if (a >= skinV) fail("vertex $i anchor $a out of range")
                    anc[3 * i + k] = a
                }
                val b0 = c.u8(); val b1 = c.u8()
                if (b0 + b1 > 255) fail("vertex $i barycentrics")
                bar[3 * i] = b0 / 255.0; bar[3 * i + 1] = b1 / 255.0; bar[3 * i + 2] = (255 - b0 - b1) / 255.0
                tr[i] = c.u8() / 255.0
                dep[i] = c.u8() * DEPTH_UNIT
                val g = c.u8()
                if (g >= ng) fail("vertex $i group $g")
                grp[i] = g.toByte()
                val f = c.u8()
                if (f and 3 == 3 || f and 0xc0 != 0) fail("vertex $i flags $f")
                flg[i] = f.toByte()
                for (k in 0 until 3) col[3 * i + k] = c.u8().toByte()
            }
            c.need(iCount.toLong() * 2)
            val idx = IntArray(iCount)
            for (i in 0 until iCount) {
                val x = c.u16()
                if (x >= v) fail("index $x out of range")
                idx[i] = x
            }
            val keys = ArrayList<String>(ng); val kinds = ArrayList<Char>(ng)
            for (g in 0 until ng) {
                val k = c.str()
                if (k.isEmpty() || !k.all { it in 'a'..'z' || it == '_' }) fail("group key '$k'")
                val kd = c.u8().toChar()
                if (kd !in "mbf") fail("group $k kind $kd")
                keys += k; kinds += kd
            }
            if (keys.toSet().size != keys.size) fail("duplicate group")
            if (c.tag() != "KEND") fail("no KEND after the groups")
            if (c.pos != bytes.size) fail("trailing bytes")
            return KMuscles(v, pos, nrm, jnt, wts, anc, bar, tr, dep, grp, flg, col, idx, keys, kinds, skinV, sha.toString(), nb)
        }

        private fun fail(msg: String): Nothing = throw KMeshFormatException("kmus: $msg")
    }
}

/**
 * The muscles' runtime (anatomy.runtime_muscles, R1 "shared with muscles"): after the body's [BodyDeformer] posed the
 * skin, each muscle vertex is
 *   LBS(rest, its weights) + transfer x the skin's own pose offset (final - LBS) at its anchor point,
 * then the skin guard keeps it at least max(1.5 mm, 0.6 x its bind depth) under its anchor triangle's posed plane
 * (scaled by transfer: rigid bones are left alone). Normals turn with the LBS rotation. Allocation-free per frame.
 */
class MuscleDeformer(val muscles: KMuscles, skin: KMesh) {
    private val v = muscles.vertexCount
    /** Posed positions (3 per vertex) and normals (3 per vertex) after [deform]. */
    val positions = DoubleArray(3 * v)
    val normals = FloatArray(3 * v)
    /** +1 if the skin's triangles wind counter-clockwise seen from outside. */
    private val outward: Double

    init {
        muscles.checkSkin(skin)
        var vol = 0.0
        val p = skin.positions; val ix = skin.indices
        for (t in 0 until ix.size / 3) {
            val a = 3 * ix[3 * t]; val b = 3 * ix[3 * t + 1]; val c = 3 * ix[3 * t + 2]
            vol += p[a] * (p[b + 1] * p[c + 2] - p[b + 2] * p[c + 1]) - p[a + 1] * (p[b] * p[c + 2] - p[b + 2] * p[c]) +
                p[a + 2] * (p[b] * p[c + 1] - p[b + 1] * p[c])
        }
        outward = if (vol > 0) 1.0 else -1.0
    }

    /**
     * [m]: the bone matrices (12 per bone); [skinLbs] and [skinFinal]: the skin's LBS-only and final posed positions
     * (3 per skin vertex), as [BodyDeformer.lbsPositions] and [BodyDeformer.positions] give them.
     */
    fun deform(m: DoubleArray, skinLbs: DoubleArray, skinFinal: DoubleArray) {
        val mu = muscles
        val p = mu.positions; val jn = mu.joints; val w = mu.weights; val nr = mu.normals
        val an = mu.anchor; val ba = mu.bary
        for (i in 0 until v) {
            val x = p[3 * i]; val y = p[3 * i + 1]; val z = p[3 * i + 2]
            var ox = 0.0; var oy = 0.0; var oz = 0.0
            var r00 = 0.0; var r01 = 0.0; var r02 = 0.0; var r10 = 0.0; var r11 = 0.0; var r12 = 0.0; var r20 = 0.0; var r21 = 0.0; var r22 = 0.0
            for (k in 0 until 4) {
                val wk = w[4 * i + k]
                if (wk == 0.0) continue
                val b = 12 * jn[4 * i + k]
                r00 += wk * m[b]; r01 += wk * m[b + 1]; r02 += wk * m[b + 2]
                r10 += wk * m[b + 4]; r11 += wk * m[b + 5]; r12 += wk * m[b + 6]
                r20 += wk * m[b + 8]; r21 += wk * m[b + 9]; r22 += wk * m[b + 10]
                ox += wk * (m[b] * x + m[b + 1] * y + m[b + 2] * z + m[b + 3])
                oy += wk * (m[b + 4] * x + m[b + 5] * y + m[b + 6] * z + m[b + 7])
                oz += wk * (m[b + 8] * x + m[b + 9] * y + m[b + 10] * z + m[b + 11])
            }
            val tr = mu.transfer[i]
            if (tr > 0.0) {
                val a = 3 * an[3 * i]; val b = 3 * an[3 * i + 1]; val c = 3 * an[3 * i + 2]
                val u0 = ba[3 * i]; val u1 = ba[3 * i + 1]; val u2 = ba[3 * i + 2]
                ox += tr * (u0 * (skinFinal[a] - skinLbs[a]) + u1 * (skinFinal[b] - skinLbs[b]) + u2 * (skinFinal[c] - skinLbs[c]))
                oy += tr * (u0 * (skinFinal[a + 1] - skinLbs[a + 1]) + u1 * (skinFinal[b + 1] - skinLbs[b + 1]) + u2 * (skinFinal[c + 1] - skinLbs[c + 1]))
                oz += tr * (u0 * (skinFinal[a + 2] - skinLbs[a + 2]) + u1 * (skinFinal[b + 2] - skinLbs[b + 2]) + u2 * (skinFinal[c + 2] - skinLbs[c + 2]))
                // the skin guard: the anchor triangle's posed plane
                val e1x = skinFinal[b] - skinFinal[a]; val e1y = skinFinal[b + 1] - skinFinal[a + 1]; val e1z = skinFinal[b + 2] - skinFinal[a + 2]
                val e2x = skinFinal[c] - skinFinal[a]; val e2y = skinFinal[c + 1] - skinFinal[a + 1]; val e2z = skinFinal[c + 2] - skinFinal[a + 2]
                var nx = (e1y * e2z - e1z * e2y) * outward; var ny = (e1z * e2x - e1x * e2z) * outward; var nz = (e1x * e2y - e1y * e2x) * outward
                val nl = Math.sqrt(nx * nx + ny * ny + nz * nz)
                val inv = 1.0 / Math.max(nl, 1e-20)
                nx *= inv; ny *= inv; nz *= inv
                val px = u0 * skinFinal[a] + u1 * skinFinal[b] + u2 * skinFinal[c]
                val py = u0 * skinFinal[a + 1] + u1 * skinFinal[b + 1] + u2 * skinFinal[c + 1]
                val pz = u0 * skinFinal[a + 2] + u1 * skinFinal[b + 2] + u2 * skinFinal[c + 2]
                val keep = Math.max(GUARD, KEEP * mu.depth[i])
                val d = (ox - px) * nx + (oy - py) * ny + (oz - pz) * nz + keep
                if (d > 0) { val s = d * tr; ox -= s * nx; oy -= s * ny; oz -= s * nz }
            }
            positions[3 * i] = ox; positions[3 * i + 1] = oy; positions[3 * i + 2] = oz
            val a0 = nr[3 * i].toDouble(); val a1 = nr[3 * i + 1].toDouble(); val a2 = nr[3 * i + 2].toDouble()
            val qx = r00 * a0 + r01 * a1 + r02 * a2; val qy = r10 * a0 + r11 * a1 + r12 * a2; val qz = r20 * a0 + r21 * a1 + r22 * a2
            val ql = 1.0 / Math.max(Math.sqrt(qx * qx + qy * qy + qz * qz), 1e-12)
            normals[3 * i] = (qx * ql).toFloat(); normals[3 * i + 1] = (qy * ql).toFloat(); normals[3 * i + 2] = (qz * ql).toFloat()
        }
    }

    companion object {
        /** anatomy.GUARD and KEEP. */
        const val GUARD = 0.0015
        const val KEEP = 0.6
    }
}
