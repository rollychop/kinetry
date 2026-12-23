package app.klabs.kinetry.diet.d4

import app.klabs.kinetry.diet.barcode.BarcodeConsensus
import app.klabs.kinetry.diet.barcode.BarcodeReader
import app.klabs.kinetry.diet.barcode.Luma
import com.google.zxing.BarcodeFormat
import com.google.zxing.oned.EAN13Writer
import com.google.zxing.oned.EAN8Writer
import com.google.zxing.oned.UPCAWriter
import com.google.zxing.oned.UPCEWriter
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * BarcodeDecodeTest (docs/diet-plan.md §11 D4): ZXing's writers (test scope only; R8 drops them from the app)
 * draw EAN-13, UPC-A, EAN-8 and UPC-E codes into camera-like frames, which go through [BarcodeReader]'s own path:
 * a Y plane with row padding, the sensor's rotation, the guide band, blur, noise and a small tilt.
 */
class BarcodeDecodeTest {
    private val reader = BarcodeReader()

    @Test fun ean13Upright() = assertEquals(EAN13, read(frame(EAN13, BarcodeFormat.EAN_13)))

    @Test fun upcA() {
        // ZXing reads a UPC-A as the 12-digit number; lookups also try its 13-digit spelling.
        assertEquals(UPCA, read(frame(UPCA, BarcodeFormat.UPC_A)))
    }

    @Test fun ean8() = assertEquals(EAN8, read(frame(EAN8, BarcodeFormat.EAN_8)))

    @Test fun upcEIsExpanded() = assertEquals("042100005264", read(frame("04252614", BarcodeFormat.UPC_E)))

    @Test fun sensorRotationsAreTurnedUpright() {
        // The sensor's frame is the shown picture turned back by the rotation CameraX reports.
        for (rot in listOf(0, 90, 180, 270)) {
            val shown = frame(EAN13, BarcodeFormat.EAN_13)
            var sensor = shown
            repeat((360 - rot) % 360 / 90) { sensor = sensor.rotate90() }
            assertEquals(EAN13, reader.read(sensor.bytes, sensor.width, sensor.height, rotationDegrees = rot), "rotation $rot")
        }
    }

    @Test fun packHeldAcrossTheBox() {
        // Bars horizontal on screen (the pack turned 90°): the band is also read turned.
        val shown = frame(EAN13, BarcodeFormat.EAN_13, w = 720, h = 1280, moduleW = 3).rotate90()
        assertEquals(EAN13, reader.read(shown.bytes, shown.width, shown.height, band = BarcodeReader.Band.WHOLE))
    }

    @Test fun rowStridePaddingIsSkipped() {
        val f = frame(EAN13, BarcodeFormat.EAN_13)
        val stride = f.width + 64
        val padded = ByteArray(stride * f.height) { 0x7F }
        for (row in 0 until f.height) System.arraycopy(f.bytes, row * f.width, padded, row * stride, f.width)
        assertEquals(EAN13, reader.read(padded, f.width, f.height, rowStride = stride))
    }

    @Test fun blurredAndNoisy() {
        val f = noise(blur(frame(EAN13, BarcodeFormat.EAN_13, moduleW = 4), radius = 2), amplitude = 18)
        assertEquals(EAN13, read(f))
    }

    @Test fun dimLowContrast() {
        val f = contrast(frame(UPCA, BarcodeFormat.UPC_A, moduleW = 4), dark = 70, light = 140)
        assertEquals(UPCA, read(f))
    }

    @Test fun slightTilt() {
        val f = tilt(frame(EAN13, BarcodeFormat.EAN_13, moduleW = 4), degrees = 6.0)
        assertEquals(EAN13, read(f))
    }

    @Test fun blankFrameReadsNothing() {
        val blank = Luma(ByteArray(1280 * 720) { 0x80.toByte() }, 1280, 720)
        assertNull(read(blank))
        val random = Random(7)
        val junk = Luma(ByteArray(1280 * 720) { random.nextInt(256).toByte() }, 1280, 720)
        assertNull(read(junk))
    }

    @Test fun wrongCheckDigitIsRefused() {
        assertNull(BarcodeReader.normalise("8901058000291", BarcodeFormat.EAN_13))
        assertEquals("8901058000290", BarcodeReader.normalise("8901058000290", BarcodeFormat.EAN_13))
    }

    @Test fun consensusNeedsTwoReads() {
        val c = BarcodeConsensus(windowMs = 1_500)
        assertNull(c.offer(EAN13, 0))
        assertNull(c.offer(null, 100))
        assertEquals(EAN13, c.offer(EAN13, 200))
        // Accepted once; the next read starts over.
        assertNull(c.offer(EAN13, 300))
        // A misread of another number in between doesn't start over (A, B, A counts).
        assertNull(c.offer(UPCA, 400))
        assertEquals(EAN13, c.offer(EAN13, 500))
        assertNull(c.offer(EAN13, 600))
        // Too far apart.
        assertNull(c.offer(EAN8, 1_000))
        assertNull(c.offer(EAN8, 3_000))
        assertEquals(EAN8, c.offer(EAN8, 3_100))
    }

    @Test fun lumaRotateAndCrop() {
        val l = Luma(byteArrayOf(1, 2, 3, 4, 5, 6), 3, 2) // 1 2 3 / 4 5 6
        val r = l.rotate90() // 4 1 / 5 2 / 6 3
        assertEquals(2, r.width)
        assertEquals(3, r.height)
        assertEquals(listOf(4, 1, 5, 2, 6, 3), r.bytes.map { it.toInt() })
        val c = Luma(ByteArray(100) { it.toByte() }, 10, 10).crop(BarcodeReader.Band(0.5f, 0.2f))
        assertEquals(5, c.width)
        assertEquals(2, c.height)
        assertEquals(42, c.at(0, 0))
    }

    private fun read(l: Luma): String? = reader.read(l.bytes, l.width, l.height)

    companion object {
        const val EAN13 = "8901058000290"
        const val UPCA = "012345678905"
        const val EAN8 = "12345670"

        /** A light frame with the code drawn black in the middle, [moduleW] pixels per bar module. */
        fun frame(code: String, format: BarcodeFormat, w: Int = 1280, h: Int = 720, moduleW: Int = 4): Luma {
            val writer = when (format) {
                BarcodeFormat.EAN_13 -> EAN13Writer()
                BarcodeFormat.UPC_A -> UPCAWriter()
                BarcodeFormat.EAN_8 -> EAN8Writer()
                BarcodeFormat.UPC_E -> UPCEWriter()
                else -> error("format")
            }
            val m = writer.encode(code, format, 0, 0)
            val barW = m.width * moduleW
            val barH = h / 4
            val left = (w - barW) / 2
            val top = (h - barH) / 2
            val bytes = ByteArray(w * h) { 0xE6.toByte() }
            for (y in top until top + barH) for (x in left until left + barW) {
                if (m.get((x - left) / moduleW, 0)) bytes[y * w + x] = 0x14
            }
            return Luma(bytes, w, h)
        }

        fun blur(l: Luma, radius: Int): Luma {
            val out = ByteArray(l.bytes.size)
            for (y in 0 until l.height) for (x in 0 until l.width) {
                var sum = 0
                var n = 0
                for (dx in -radius..radius) {
                    val xx = x + dx
                    if (xx in 0 until l.width) { sum += l.at(xx, y); n++ }
                }
                out[y * l.width + x] = (sum / n).toByte()
            }
            return Luma(out, l.width, l.height)
        }

        fun noise(l: Luma, amplitude: Int, seed: Int = 3): Luma {
            val r = Random(seed)
            return Luma(ByteArray(l.bytes.size) { i -> (l.at(i % l.width, i / l.width) + r.nextInt(-amplitude, amplitude + 1)).coerceIn(0, 255).toByte() }, l.width, l.height)
        }

        fun contrast(l: Luma, dark: Int, light: Int): Luma =
            Luma(ByteArray(l.bytes.size) { i -> (dark + (light - dark) * l.at(i % l.width, i / l.width) / 255).toByte() }, l.width, l.height)

        /** Turned by a small angle around the centre (nearest neighbour), as a pack not quite level. */
        fun tilt(l: Luma, degrees: Double): Luma {
            val a = Math.toRadians(degrees)
            val cx = l.width / 2.0
            val cy = l.height / 2.0
            val out = ByteArray(l.bytes.size) { 0xE6.toByte() }
            for (y in 0 until l.height) for (x in 0 until l.width) {
                val sx = (cos(a) * (x - cx) + sin(a) * (y - cy) + cx).roundToInt()
                val sy = (-sin(a) * (x - cx) + cos(a) * (y - cy) + cy).roundToInt()
                if (sx in 0 until l.width && sy in 0 until l.height) out[y * l.width + x] = l.bytes[sy * l.width + sx]
            }
            return Luma(out, l.width, l.height)
        }
    }
}
