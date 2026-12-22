package app.klabs.kinetry.core.replay

/** A motion replay file that can't be read past some point. */
class ReplayFormatException(message: String) : RuntimeException(message)

/**
 * A growable little-endian byte buffer: unsigned LEB128 varints, zigzag varints, fixed-width ints and
 * float32. Reused between chunks ([reset]), so recording allocates nothing per frame once it has grown.
 */
class ByteSink(initial: Int = 4096) {
    var bytes = ByteArray(initial)
        private set
    var size = 0
        private set

    fun reset() {
        size = 0
    }

    private fun ensure(n: Int) {
        if (size + n <= bytes.size) return
        var cap = bytes.size * 2
        while (cap < size + n) cap *= 2
        bytes = bytes.copyOf(cap)
    }

    fun u8(v: Int) {
        ensure(1)
        bytes[size++] = v.toByte()
    }

    fun u16(v: Int) {
        ensure(2)
        bytes[size++] = v.toByte()
        bytes[size++] = (v ushr 8).toByte()
    }

    fun u32(v: Int) {
        ensure(4)
        for (i in 0 until 4) bytes[size++] = (v ushr (8 * i)).toByte()
    }

    fun f32(v: Float) = u32(java.lang.Float.floatToRawIntBits(v))

    /** Unsigned LEB128 (a negative [v] would take 10 bytes; use [zz] for signed values). */
    fun varint(v: Long) {
        ensure(10)
        var x = v
        while (x and 0x7FL.inv() != 0L) {
            bytes[size++] = ((x and 0x7F) or 0x80).toByte()
            x = x ushr 7
        }
        bytes[size++] = x.toByte()
    }

    fun varint(v: Int) = varint(v.toLong() and 0xFFFFFFFFL)

    /** Zigzag-encoded signed varint. */
    fun zz(v: Long) = varint((v shl 1) xor (v shr 63))

    fun zz(v: Int) = zz(v.toLong())

    fun write(b: ByteArray, off: Int = 0, len: Int = b.size) {
        ensure(len)
        System.arraycopy(b, off, bytes, size, len)
        size += len
    }

    fun toByteArray(): ByteArray = bytes.copyOf(size)
}

/** Reads what [ByteSink] writes, from [buf] between [pos] and [end]; throws [ReplayFormatException] past the end. */
class ByteSource(private val buf: ByteArray, var pos: Int = 0, val end: Int = buf.size) {
    val remaining: Int get() = end - pos

    private fun need(n: Int) {
        if (n < 0 || pos + n > end) throw ReplayFormatException("unexpected end of data")
    }

    fun u8(): Int {
        need(1)
        return buf[pos++].toInt() and 0xFF
    }

    fun u16(): Int {
        need(2)
        val v = (buf[pos].toInt() and 0xFF) or ((buf[pos + 1].toInt() and 0xFF) shl 8)
        pos += 2
        return v
    }

    fun u32(): Int {
        need(4)
        var v = 0
        for (i in 0 until 4) v = v or ((buf[pos + i].toInt() and 0xFF) shl (8 * i))
        pos += 4
        return v
    }

    fun f32(): Float = java.lang.Float.intBitsToFloat(u32())

    fun varint(): Long {
        var shift = 0
        var out = 0L
        while (true) {
            if (shift > 63) throw ReplayFormatException("varint too long")
            val b = u8()
            out = out or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return out
            shift += 7
        }
    }

    /** A varint that must fit an Int (lengths, counts). */
    fun varInt(): Int {
        val v = varint()
        if (v < 0 || v > Int.MAX_VALUE) throw ReplayFormatException("value out of range")
        return v.toInt()
    }

    fun zz(): Long {
        val v = varint()
        return (v ushr 1) xor -(v and 1)
    }

    fun zzInt(): Int {
        val v = zz()
        if (v < Int.MIN_VALUE || v > Int.MAX_VALUE) throw ReplayFormatException("value out of range")
        return v.toInt()
    }

    fun bytes(n: Int): ByteArray {
        need(n)
        return buf.copyOfRange(pos, pos + n).also { pos += n }
    }

    fun skip(n: Int) {
        need(n)
        pos += n
    }
}
