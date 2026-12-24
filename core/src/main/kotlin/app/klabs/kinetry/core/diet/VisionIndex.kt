package app.klabs.kinetry.core.diet

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The food photo index (docs/diet-plan.md §9.2), written in CI by tools/diet-data/vision/index_file.py: the text
 * embedding of each dish (food ids in the base pack, `kin:<recipe>`) and of the non-food prompts, tied to the
 * SHA-256 of the one model file it was built with. Little-endian:
 * `"KVIX"`, u16 version, u16 dim D, u32 dishes N, u32 non-food M, 32-byte model SHA-256,
 * N × (u16 length + UTF-8 id), (N + M) × D float16.
 */
class VisionIndex(
    val modelSha256: String,
    val dim: Int,
    val ids: List<String>,
    /** N × D, row-major, L2-normalised. */
    val dishes: FloatArray,
    /** M × D, row-major, L2-normalised. */
    val nonFood: FloatArray,
) {
    val nonFoodCount: Int get() = if (dim == 0) 0 else nonFood.size / dim

    class BadIndex(message: String) : IllegalArgumentException(message)

    companion object {
        const val MAGIC = "KVIX"
        const val VERSION = 1
        /** More would be a bug, not a dish list (the base pack has a few hundred dishes). */
        private const val MAX_ITEMS = 50_000
        private const val MAX_DIM = 4096

        fun parse(bytes: ByteArray): VisionIndex {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            fun need(n: Int) { if (b.remaining() < n) throw BadIndex("index cut short") }
            need(16)
            val magic = ByteArray(4).also { b.get(it) }.decodeToString()
            if (magic != MAGIC) throw BadIndex("not an index file")
            val version = b.short.toInt() and 0xFFFF
            if (version != VERSION) throw BadIndex("index version $version")
            val dim = b.short.toInt() and 0xFFFF
            val n = b.int
            val m = b.int
            if (dim !in 1..MAX_DIM || n !in 0..MAX_ITEMS || m !in 0..MAX_ITEMS) throw BadIndex("bad counts")
            need(32)
            val sha = ByteArray(32).also { b.get(it) }.joinToString("") { "%02x".format(it) }
            val ids = ArrayList<String>(n)
            repeat(n) {
                need(2)
                val len = b.short.toInt() and 0xFFFF
                need(len)
                ids += ByteArray(len).also { b.get(it) }.decodeToString()
            }
            if (b.remaining() != (n + m) * dim * 2) throw BadIndex("vector bytes ${b.remaining()} != ${(n + m) * dim * 2}")
            if (ids.toSet().size != ids.size) throw BadIndex("duplicate dish ids")
            val dishes = FloatArray(n * dim) { halfToFloat(b.short) }
            val nonFood = FloatArray(m * dim) { halfToFloat(b.short) }
            checkRows(dishes, dim)
            checkRows(nonFood, dim)
            return VisionIndex(sha, dim, ids, dishes, nonFood)
        }

        /** How far a row's length may be from 1: the writer L2-normalises, and float16 rounding is about 1e-3. */
        const val NORM_TOLERANCE = 0.05

        /** Every row finite and unit length: a corrupted (NaN, infinite or zeroed) row would make every score wrong. */
        private fun checkRows(v: FloatArray, dim: Int) {
            for (r in 0 until v.size / dim) {
                var n = 0.0
                for (i in r * dim until (r + 1) * dim) {
                    val x = v[i]
                    if (!x.isFinite()) throw BadIndex("row $r is not finite")
                    n += x.toDouble() * x
                }
                if (kotlin.math.abs(kotlin.math.sqrt(n) - 1.0) > NORM_TOLERANCE) throw BadIndex("row $r is not unit length")
            }
        }

        /** IEEE 754 half precision to float (subnormals, infinities and NaN included). */
        fun halfToFloat(h: Short): Float {
            val bits = h.toInt() and 0xFFFF
            val sign = bits ushr 15
            val exp = (bits ushr 10) and 0x1F
            val mant = bits and 0x3FF
            val f = when (exp) {
                0 -> if (mant == 0) 0f else (mant / 1024f) * Math.pow(2.0, -14.0).toFloat()
                31 -> if (mant == 0) Float.POSITIVE_INFINITY else Float.NaN
                else -> Float.fromBits(((exp - 15 + 127) shl 23) or (mant shl 13))
            }
            return if (sign == 1) -f else f
        }
    }
}
