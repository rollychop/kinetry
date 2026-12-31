package app.klabs.kinetry.core.render3d

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * A prop's mesh (packs P2: equipment as data, our own work, baked in tools/motion), drawn rigidly wherever the move
 * puts it. .kprop format 1, little-endian: 'KPRP', u16 format, f32 reach (farthest point from the middle, for the
 * framing), u32 vertex count V, u32 index count I, u8 group count, each group u8 material ([Material]) and u32 index
 * count (the groups split the indices in order), then V x (f32 position, f32 normal), I x u16 indices, 'KEND'.
 */
class KProp(val vertices: FloatArray, val indices: ShortArray, val groups: List<Pair<Material, Int>>, val reach: Double) {
    /** The flat finishes the renderer has for props. */
    enum class Material { STEEL, RUBBER }

    companion object {
        const val FORMAT = 1
        const val MAX_FILE = 512 * 1024
        private const val MAX_VERTS = 16_000

        fun read(bytes: ByteArray): KProp {
            if (bytes.size < 24 || bytes.size > MAX_FILE) fail("size ${bytes.size}")
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            try {
                if (String(ByteArray(4).also { b.get(it) }, Charsets.ISO_8859_1) != "KPRP") fail("not a .kprop")
                val format = b.short.toInt() and 0xffff
                if (format != FORMAT) fail("format $format")
                val reach = b.float.toDouble()
                if (!reach.isFinite() || reach <= 0 || reach > 3) fail("reach")
                val nv = b.int; val ni = b.int
                if (nv !in 3..MAX_VERTS || ni !in 3..6 * MAX_VERTS || ni % 3 != 0) fail("counts")
                val ng = b.get().toInt() and 0xff
                if (ng !in 1..8) fail("groups")
                var sum = 0
                val groups = List(ng) {
                    val m = Material.entries.getOrNull(b.get().toInt() and 0xff) ?: fail("material")
                    val c = b.int
                    if (c < 0 || c % 3 != 0) fail("group size")
                    sum += c
                    m to c
                }
                if (sum != ni) fail("groups do not cover the indices")
                val v = FloatArray(6 * nv) { b.float }
                for (i in 0 until nv) {
                    for (k in 0 until 3) if (!v[6 * i + k].isFinite() || abs(v[6 * i + k]) > reach + 1e-4) fail("vertex outside the reach")
                    val nx = v[6 * i + 3]; val ny = v[6 * i + 4]; val nz = v[6 * i + 5]
                    if (!(abs(nx * nx + ny * ny + nz * nz - 1f) < 1e-3f)) fail("normal")
                }
                val ix = ShortArray(ni) { b.short }
                for (x in ix) if ((x.toInt() and 0xffff) >= nv) fail("index")
                if (String(ByteArray(4).also { b.get(it) }, Charsets.ISO_8859_1) != "KEND" || b.hasRemaining()) fail("no end marker")
                return KProp(v, ix, groups, reach)
            } catch (e: java.nio.BufferUnderflowException) {
                fail("truncated")
            }
        }

        private fun fail(msg: String): Nothing = throw RenderException("kprop: $msg")
    }
}
