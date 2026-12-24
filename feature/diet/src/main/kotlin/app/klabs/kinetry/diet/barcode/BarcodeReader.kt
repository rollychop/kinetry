package app.klabs.kinetry.diet.barcode

import app.klabs.kinetry.core.diet.Gtin
import com.google.zxing.BarcodeFormat
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.BitArray
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.oned.MultiFormatUPCEANReader
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Reads retail barcodes (EAN-13, EAN-8, UPC-A, UPC-E) from a camera frame's luminance (the Y plane), with ZXing's
 * 1D readers only (docs/diet-plan.md §9.5). Pure JVM: no Android class, so it is tested on generated images.
 *
 * Only the guide box's band is copied out of the plane, straight from the sensor's rows (the band is mapped
 * through the rotation, so the frame is never turned or copied whole), into one array kept between frames.
 * [LINES] lines across the band are read from the middle out, each in both directions, with one histogram
 * binarizer (the 1D readers only use its rows). "Along the box" (bars upright on screen) and "across" (the pack
 * turned 90°) are the band's rows and columns; with `alternate`, the way that last read a code is tried on every
 * frame and the other on every other frame, and each frame reads lines a third of a step on from the last, so
 * three frames cover three times the lines. Nothing is kept: the bytes are overwritten by the next frame.
 * Not thread-safe; one reader per analysis thread.
 */
class BarcodeReader {
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E),
    )
    private val reader = MultiFormatUPCEANReader(hints)
    private var bandBytes = ByteArray(0)
    private var bits = BitArray(1)
    private var matrixBytes = ByteArray(0)
    private var acrossFirst = false
    private var frames = 0L
    private var staggered = false

    /**
     * The barcode number in [y] (a [width] × [height] luminance plane whose rows are [rowStride] bytes apart),
     * or null. [band] is the part of the upright image to read (the guide box with some margin).
     */
    fun read(
        y: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int = width,
        rotationDegrees: Int = 0,
        band: Band = Band.GUIDE,
        alternate: Boolean = false,
    ): String? = read(ByteBuffer.wrap(y), width, height, rowStride, rotationDegrees, band, alternate)

    /** The same, from a camera plane's buffer (read row by row; only its position is moved). */
    fun read(
        plane: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        rotationDegrees: Int,
        band: Band = Band.GUIDE,
        alternate: Boolean = false,
    ): String? {
        if (width < 1 || height < 1 || rowStride < width) return null
        val rot = ((rotationDegrees % 360 + 360) % 360) / 90 * 90
        val s = band.toSensor(rot)
        val left = (s.left * width).toInt().coerceIn(0, width - 1)
        val top = (s.top * height).toInt().coerceIn(0, height - 1)
        val w = ((s.right * width).toInt() - left).coerceIn(1, width - left)
        val h = ((s.bottom * height).toInt() - top).coerceIn(1, height - top)
        if (max(w, h) < MIN_SIDE) return null
        if (bandBytes.size < w * h) bandBytes = ByteArray(w * h)
        for (row in 0 until h) {
            val at = (top + row) * rowStride + left
            if (at + w > plane.limit()) return null
            plane.position(at)
            plane.get(bandBytes, row * w, w)
        }
        // Along the box = upright rows: the sensor's rows when it isn't turned (or turned half-way), else its columns.
        val alongIsRow = rot == 0 || rot == 180
        frames++
        staggered = alternate
        val tryOther = !alternate || frames % 2 == 0L
        val firstAcross = alternate && acrossFirst
        decodeLines(w, h, rows = alongIsRow != firstAcross)?.let { acrossFirst = firstAcross; return it }
        if (!tryOther) return null
        return decodeLines(w, h, rows = alongIsRow == firstAcross)?.also { acrossFirst = !firstAcross }
    }

    /** Reads a whole upright plane (tests). */
    fun decode(luma: Luma): String? = read(luma.bytes, luma.width, luma.height, band = Band.WHOLE)

    /** Clears the band's bytes (the screen is closing). */
    fun clear() {
        bandBytes.fill(0)
        matrixBytes.fill(0)
    }

    /**
     * Reads up to [LINES] lines of the band (its rows, or its columns when [rows] is false), from the middle out,
     * each forwards and backwards. The first valid number wins.
     */
    private fun decodeLines(w: Int, h: Int, rows: Boolean): String? {
        val length = if (rows) w else h
        val count = if (rows) h else w
        if (length < MIN_SIDE) return null
        if (bits.size != length) bits = BitArray(length)
        val binarizer = GlobalHistogramBinarizer(BandSource(rows, w, h, length, count))
        val n = min(LINES, count)
        val step = count.toFloat() / n
        val shift = if (staggered) (frames % 3) / 3f else 0.5f
        val mid = n / 2
        for (k in 0 until n) {
            // The middle line, then one either side, and so on.
            val idx = if (k % 2 == 0) mid + k / 2 else mid - (k + 1) / 2
            if (idx !in 0 until n) continue
            val y = ((idx + shift) * step).toInt().coerceIn(0, count - 1)
            val row = try {
                binarizer.getBlackRow(y, bits)
            } catch (e: ReaderException) {
                continue
            }
            for (attempt in 0..1) {
                if (attempt == 1) row.reverse()
                val result = try {
                    reader.decodeRow(y, row, hints)
                } catch (e: ReaderException) {
                    null
                } catch (e: IllegalArgumentException) {
                    null
                }
                if (result != null) normalise(result.text, result.barcodeFormat)?.let { return it }
            }
        }
        return null
    }

    /** ZXing's view of the band: line i is band row i, or band column i gathered into ZXing's reused array. */
    private inner class BandSource(
        private val rows: Boolean,
        private val w: Int,
        private val h: Int,
        length: Int,
        count: Int,
    ) : LuminanceSource(length, count) {
        override fun getRow(y: Int, row: ByteArray?): ByteArray {
            val out = if (row == null || row.size < width) ByteArray(width) else row
            if (rows) {
                System.arraycopy(bandBytes, y * w, out, 0, w)
            } else {
                var i = y
                for (x in 0 until h) { out[x] = bandBytes[i]; i += w }
            }
            return out
        }

        // The 1D readers never ask for the whole matrix; this keeps the contract if anything does.
        override fun getMatrix(): ByteArray {
            if (matrixBytes.size < width * height) matrixBytes = ByteArray(width * height)
            val r = ByteArray(width)
            for (yy in 0 until height) getRow(yy, r).copyInto(matrixBytes, yy * width, 0, width)
            return matrixBytes
        }
    }

    /**
     * The part of the upright frame to read, as fractions of its width and height (0 = left or top edge).
     * Normally the on-screen guide box mapped into the frame ([fromView]), with a margin so a pack needn't be exact.
     */
    data class Band(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        /** A centred band of [widthFraction] × [heightFraction]. */
        constructor(widthFraction: Float, heightFraction: Float) :
            this((1 - widthFraction) / 2, (1 - heightFraction) / 2, (1 + widthFraction) / 2, (1 + heightFraction) / 2)

        /** The same part in the sensor's frame, which is turned [rot] degrees clockwise to be shown upright. */
        internal fun toSensor(rot: Int): Band = when (rot) {
            90 -> Band(top, 1 - right, bottom, 1 - left)
            180 -> Band(1 - right, 1 - bottom, 1 - left, 1 - top)
            270 -> Band(1 - bottom, left, 1 - top, right)
            else -> this
        }

        companion object {
            /** Until the screen reports its guide box: a centred band a little larger than the box. */
            val GUIDE = Band(0.9f, 0.6f)
            val WHOLE = Band(1f, 1f)

            /**
             * The band for a guide box drawn at [box] (pixels) over a preview of [viewW] × [viewH] that shows an
             * upright frame of [imageW] × [imageH] scaled to fill and centred (PreviewView FILL_CENTER), with a
             * margin of [marginY] of the box's height above and below and [marginX] of its width at the sides.
             * [GUIDE] while the sizes aren't known.
             */
            fun fromView(
                box: Box,
                viewW: Float,
                viewH: Float,
                imageW: Int,
                imageH: Int,
                marginX: Float = 0.05f,
                marginY: Float = 0.3f,
            ): Band {
                if (viewW <= 0f || viewH <= 0f || imageW <= 0 || imageH <= 0 || box.right <= box.left || box.bottom <= box.top) return GUIDE
                val scale = max(viewW / imageW, viewH / imageH)
                val offX = (viewW - imageW * scale) / 2
                val offY = (viewH - imageH * scale) / 2
                val mx = (box.right - box.left) * marginX
                val my = (box.bottom - box.top) * marginY
                fun fx(x: Float) = ((x - offX) / scale / imageW).coerceIn(0f, 1f)
                fun fy(y: Float) = ((y - offY) / scale / imageH).coerceIn(0f, 1f)
                val b = Band(fx(box.left - mx), fy(box.top - my), fx(box.right + mx), fy(box.bottom + my))
                return if (b.right - b.left < 0.05f || b.bottom - b.top < 0.02f) GUIDE else b
            }
        }
    }

    /** A rectangle in view pixels (the guide box as drawn). */
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)

    companion object {
        /** Lines read across the band, per way (along, across). */
        const val LINES = 80

        /** No retail code fits in fewer pixels (EAN-8 is 67 modules wide). */
        private const val MIN_SIDE = 60

        /** The number as Kinetry stores it: UPC-E expanded to UPC-A; null when the check digit is wrong. */
        fun normalise(text: String, format: BarcodeFormat): String? {
            val code = if (format == BarcodeFormat.UPC_E) Gtin.upcEToUpcA(text) ?: return null else text
            return code.takeIf { Gtin.isValid(it) }
        }
    }
}

/** An owned, tightly packed luminance plane (one byte per pixel, rows [width] apart). Tests and fixtures. */
class Luma(val bytes: ByteArray, val width: Int, val height: Int) {
    init {
        require(bytes.size >= width * height) { "plane too small" }
    }

    fun at(x: Int, y: Int): Int = bytes[y * width + x].toInt() and 0xFF

    /** The part given by [band]. */
    fun crop(band: BarcodeReader.Band): Luma {
        val left = (width * band.left).toInt().coerceIn(0, width - 1)
        val top = (height * band.top).toInt().coerceIn(0, height - 1)
        val w = ((width * band.right).toInt() - left).coerceIn(1, width - left)
        val h = ((height * band.bottom).toInt() - top).coerceIn(1, height - top)
        if (w == width && h == height) return this
        val out = ByteArray(w * h)
        for (row in 0 until h) System.arraycopy(bytes, (top + row) * width + left, out, row * w, w)
        return Luma(out, w, h)
    }

    /** Turned 90° clockwise. */
    fun rotate90(): Luma {
        val out = ByteArray(width * height)
        val nw = height
        for (y in 0 until height) {
            val src = y * width
            val nx = height - 1 - y
            for (x in 0 until width) out[x * nw + nx] = bytes[src + x]
        }
        return Luma(out, nw, width)
    }
}

/**
 * Accepts a code only once it was read twice (§9.5) within [windowMs]. Frames with no read, and misreads of
 * other numbers in between, don't reset it: A, nothing, A and A, B, A both count, so a steady pack is accepted
 * even when every other frame is misread, while two different misreads never are. After an accept it starts over.
 */
class BarcodeConsensus(private val windowMs: Long = 1_500) {
    private val seen = LinkedHashMap<String, Long>()

    /** Feeds one frame's read (or null); returns the code once it is confirmed. */
    fun offer(code: String?, nowMs: Long): String? {
        if (code == null) return null
        // Reads older than the window (or ahead of a clock that went back) no longer count.
        seen.entries.removeAll { (_, at) -> nowMs - at > windowMs || nowMs < at }
        if (seen.containsKey(code)) {
            seen.clear()
            return code
        }
        seen[code] = nowMs
        // A few distinct misreads at most; the oldest goes first.
        if (seen.size > 8) seen.remove(seen.keys.first())
        return null
    }

    fun reset() = seen.clear()
}
