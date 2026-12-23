package app.klabs.kinetry.diet.barcode

import app.klabs.kinetry.core.diet.Gtin
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.oned.MultiFormatUPCEANReader

/**
 * Reads retail barcodes (EAN-13, EAN-8, UPC-A, UPC-E) from a camera frame's luminance (the Y plane), with ZXing's
 * 1D readers only (docs/diet-plan.md §9.5). Pure JVM: no Android class, so it is tested on generated images.
 *
 * The frame is first turned upright ([rotationDegrees], as CameraX reports it), then the guide box's band is
 * read; a pack held across the box (bars horizontal) is read from the same band turned 90°. Nothing is kept: the
 * bytes are read and dropped. Not thread-safe; one reader per analysis thread.
 */
class BarcodeReader {
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E),
        DecodeHintType.TRY_HARDER to true,
    )
    private val reader = MultiFormatUPCEANReader(hints)

    /**
     * The barcode number in [y] (a [width] × [height] luminance plane whose rows are [rowStride] bytes apart),
     * or null. [band] is the part of the upright image to read, as fractions (the guide box with some margin).
     */
    fun read(
        y: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int = width,
        rotationDegrees: Int = 0,
        band: Band = Band.GUIDE,
    ): String? {
        val upright = Luma.upright(y, width, height, rowStride, rotationDegrees)
        val crop = upright.crop(band)
        return decode(crop) ?: decode(crop.rotate90())
    }

    /** Reads a whole upright plane (tests, and the band once cropped). */
    fun decode(luma: Luma): String? {
        val source = PlaneSource(luma)
        for (binarizer in listOf(HybridBinarizer(source), GlobalHistogramBinarizer(source))) {
            val result = try {
                reader.decode(BinaryBitmap(binarizer), hints)
            } catch (e: ReaderException) {
                null
            } finally {
                reader.reset()
            }
            if (result != null) return normalise(result.text, result.barcodeFormat)
        }
        return null
    }

    /** The part of the upright frame to read: fractions of its width and height, centred. */
    data class Band(val widthFraction: Float, val heightFraction: Float) {
        companion object {
            /** The on-screen guide box is wide and low; the band is a little larger so a pack needn't be exact. */
            val GUIDE = Band(0.9f, 0.6f)
            val WHOLE = Band(1f, 1f)
        }
    }

    companion object {
        /** The number as Kinetry stores it: UPC-E expanded to UPC-A; null when the check digit is wrong. */
        fun normalise(text: String, format: BarcodeFormat): String? {
            val code = if (format == BarcodeFormat.UPC_E) Gtin.upcEToUpcA(text) ?: return null else text
            return code.takeIf { Gtin.isValid(it) }
        }
    }
}

/** An owned, tightly packed luminance plane (one byte per pixel, rows [width] apart). */
class Luma(val bytes: ByteArray, val width: Int, val height: Int) {
    init {
        require(bytes.size >= width * height) { "plane too small" }
    }

    fun at(x: Int, y: Int): Int = bytes[y * width + x].toInt() and 0xFF

    /** The centred part given by [band]. */
    fun crop(band: BarcodeReader.Band): Luma {
        val w = (width * band.widthFraction).toInt().coerceIn(1, width)
        val h = (height * band.heightFraction).toInt().coerceIn(1, height)
        if (w == width && h == height) return this
        val left = (width - w) / 2
        val top = (height - h) / 2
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

    companion object {
        /** A copy of a camera plane, turned by [rotationDegrees] (0, 90, 180, 270) so it is upright as shown. */
        fun upright(y: ByteArray, width: Int, height: Int, rowStride: Int, rotationDegrees: Int): Luma {
            val packed = if (rowStride == width && y.size == width * height) y.copyOf() else ByteArray(width * height).also { out ->
                for (row in 0 until height) System.arraycopy(y, row * rowStride, out, row * width, width)
            }
            var l = Luma(packed, width, height)
            repeat(((rotationDegrees % 360 + 360) % 360) / 90) { l = l.rotate90() }
            return l
        }
    }
}

/** ZXing's view of a [Luma] (no copy: ZXing only reads). */
private class PlaneSource(private val luma: Luma) : LuminanceSource(luma.width, luma.height) {
    override fun getRow(y: Int, row: ByteArray?): ByteArray {
        val out = if (row == null || row.size < width) ByteArray(width) else row
        System.arraycopy(luma.bytes, y * width, out, 0, width)
        return out
    }

    override fun getMatrix(): ByteArray =
        if (luma.bytes.size == width * height) luma.bytes else luma.bytes.copyOf(width * height)
}

/**
 * Accepts a code only after it was read twice (§9.5) within [windowMs]: one misread frame never opens a product.
 * Frames with no read don't reset it, so a code read in frames 1 and 3 counts.
 */
class BarcodeConsensus(private val windowMs: Long = 1_500) {
    private var last: String? = null
    private var lastAt = 0L

    /** Feeds one frame's read (or null); returns the code once it is confirmed. */
    fun offer(code: String?, nowMs: Long): String? {
        if (code == null) return null
        val confirmed = code == last && nowMs - lastAt <= windowMs
        last = code
        lastAt = nowMs
        if (confirmed) {
            last = null
            return code
        }
        return null
    }

    fun reset() {
        last = null
    }
}
