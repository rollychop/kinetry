package app.klabs.kinetry.core.render3d

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A texture or probe file that can't be read; nothing of it is used. */
class TextureFormatException(message: String) : RuntimeException(message)

/**
 * A KTX 1.1 file of one compressed 2D texture with its full mip chain, as the human3d pipeline writes them
 * (etc2comp, mips down to 1x1): `RGB8_ETC2` (albedo, eyes), `RGBA8_ETC2_EAC` (hair cards, with alpha) and `R11_EAC`
 * (skin mask), or their sRGB twins. Every field and size is checked before use. [levels] are views into one direct
 * buffer, ready for `glCompressedTexImage2D`; [srgbFormat] is the format to upload colour maps with (hardware sRGB
 * decode), [internalFormat] the file's own.
 */
class Ktx1 private constructor(
    val internalFormat: Int,
    val width: Int,
    val height: Int,
    val levels: List<ByteBuffer>,
) {
    /** The format to upload a colour map with: the sRGB twin of [internalFormat] (the mask keeps its own). */
    val srgbFormat: Int get() = when (internalFormat) {
        GL.COMPRESSED_RGB8_ETC2 -> GL.COMPRESSED_SRGB8_ETC2
        GL.COMPRESSED_RGBA8_ETC2_EAC -> GL.COMPRESSED_SRGB8_ALPHA8_ETC2_EAC
        else -> internalFormat
    }

    /** True for an alpha-carrying format. */
    val hasAlpha: Boolean get() = internalFormat == GL.COMPRESSED_RGBA8_ETC2_EAC || internalFormat == GL.COMPRESSED_SRGB8_ALPHA8_ETC2_EAC

    companion object {
        private val MAGIC = byteArrayOf(0xAB.toByte(), 'K'.code.toByte(), 'T'.code.toByte(), 'X'.code.toByte(), ' '.code.toByte(),
            '1'.code.toByte(), '1'.code.toByte(), 0xBB.toByte(), '\r'.code.toByte(), '\n'.code.toByte(), 0x1A, '\n'.code.toByte())
        private const val MAX_SIZE = 4096

        /** Bytes of one ETC2 RGB level (8 bytes per 4x4 block). */
        fun etc2Bytes(w: Int, h: Int): Int = ((w + 3) / 4) * ((h + 3) / 4) * 8

        /** Bytes per 4x4 block of each format this reader takes. */
        private val BLOCK = mapOf(
            GL.COMPRESSED_RGB8_ETC2 to 8, GL.COMPRESSED_SRGB8_ETC2 to 8, GL.COMPRESSED_R11_EAC to 8,
            GL.COMPRESSED_RGBA8_ETC2_EAC to 16, GL.COMPRESSED_SRGB8_ALPHA8_ETC2_EAC to 16,
        )

        /** Bytes of one level of [format]. */
        fun levelBytes(format: Int, w: Int, h: Int): Int = ((w + 3) / 4) * ((h + 3) / 4) * (BLOCK[format] ?: 0)

        fun read(bytes: ByteArray): Ktx1 {
            if (bytes.size < 64) fail("too short")
            for (i in MAGIC.indices) if (bytes[i] != MAGIC[i]) fail("not KTX 1.1")
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            b.at(12)
            if (b.int != 0x04030201) fail("big-endian KTX not supported")
            val glType = b.int; b.int /* typeSize */; val glFormat = b.int
            val internal = b.int; b.int /* base internal */
            val w = b.int; val h = b.int; val depth = b.int; val arrays = b.int; val faces = b.int; val mips = b.int; val kv = b.int
            if (glType != 0 || glFormat != 0) fail("not a compressed texture")
            if (internal !in BLOCK) fail("format 0x${internal.toString(16)}")
            if (w !in 1..MAX_SIZE || h !in 1..MAX_SIZE || depth != 0 || arrays != 0 || faces != 1) fail("size ${w}x$h")
            val full = 1 + (31 - Integer.numberOfLeadingZeros(maxOf(w, h)))
            if (mips != full) fail("mips $mips, want the full chain $full")
            if (kv < 0 || kv > bytes.size - 64 || kv % 4 != 0) fail("key/value bytes")
            var p = 64 + kv
            val direct = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
            direct.put(bytes).rewound()
            val levels = ArrayList<ByteBuffer>(mips)
            for (lv in 0 until mips) {
                val lw = maxOf(1, w shr lv); val lh = maxOf(1, h shr lv)
                if (p + 4 > bytes.size) fail("cut at level $lv")
                val size = b.getInt(p)
                if (size != levelBytes(internal, lw, lh)) fail("level $lv: $size bytes")
                p += 4
                if (p + size > bytes.size) fail("cut at level $lv")
                levels += direct.duplicate().at(p).upTo(p + size).slice().order(ByteOrder.nativeOrder())
                p += size
                p += (4 - size % 4) % 4
            }
            if (p != bytes.size) fail("trailing bytes")
            return Ktx1(internal, w, h, levels)
        }

        private fun fail(msg: String): Nothing = throw TextureFormatException("ktx: $msg")
    }
}

/**
 * The studio light probe (tools/human3d/probe.py, `KPRB` v1): L2 spherical-harmonic irradiance (ready to use:
 * diffuse = albedo * sum sh[i] Y_i(n)) and a prefiltered specular cube in RGB9E5, level i for roughness i/(levels-1).
 */
class StudioProbe private constructor(
    val faceSize: Int,
    val levelCount: Int,
    val yawDeg: Float,
    val scale: Float,
    /** 9 x RGB. */
    val sh: FloatArray,
    /** [level][face] texels, rows top to bottom, GL cube face order. */
    val faces: List<List<ByteBuffer>>,
) {
    companion object {
        fun read(bytes: ByteArray): StudioProbe {
            if (bytes.size < 32 || bytes.size > 256_000) fail("size")
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (tag(b) != "KPRB") fail("not a probe")
            val version = b.short.toInt() and 0xffff
            if (version != 1) fail("version $version")
            val face = b.short.toInt() and 0xffff
            val levels = b.get().toInt() and 0xff
            b.at(b.position() + 3)
            if (face !in 1..256 || Integer.bitCount(face) != 1) fail("face size $face")
            val full = 1 + (31 - Integer.numberOfLeadingZeros(face))
            if (levels !in 1..full) fail("levels $levels")
            val yaw = b.float; val scale = b.float
            if (!yaw.isFinite() || !scale.isFinite() || scale <= 0f) fail("yaw/scale")
            val sh = FloatArray(27) { b.float }
            if (sh.any { !it.isFinite() } || sh[0] <= 0f) fail("sh")
            var need = 0L
            for (lv in 0 until levels) { val s = face shr lv; need += 6L * s * s * 4 }
            if (b.remaining().toLong() != need + 4) fail("texel bytes")
            val direct = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
            direct.put(bytes).rewound()
            var p = b.position()
            val out = ArrayList<List<ByteBuffer>>()
            for (lv in 0 until levels) {
                val s = face shr lv
                val n = s * s * 4
                out += List(6) {
                    val v = direct.duplicate().at(p).upTo(p + n).slice().order(ByteOrder.nativeOrder())
                    p += n
                    v
                }
            }
            b.at(p)
            if (tag(b) != "KEND") fail("no KEND")
            return StudioProbe(face, levels, yaw, scale, sh, out)
        }

        private fun tag(b: ByteBuffer) = String(ByteArray(4).also { b.get(it) }, Charsets.US_ASCII)
        private fun fail(msg: String): Nothing = throw TextureFormatException("probe: $msg")
    }
}
