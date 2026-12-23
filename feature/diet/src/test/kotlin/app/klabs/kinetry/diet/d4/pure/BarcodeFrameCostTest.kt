package app.klabs.kinetry.diet.d4

import app.klabs.kinetry.diet.barcode.BarcodeReader
import app.klabs.kinetry.diet.barcode.Luma
import app.klabs.kinetry.diet.d4.BarcodeDecodeTest.Companion.EAN13
import app.klabs.kinetry.diet.d4.BarcodeDecodeTest.Companion.frame
import com.google.zxing.BarcodeFormat
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The per-frame cost on low-end phones (code review D4a #2, docs/diet-plan.md §9.5): a 1280×720 sensor frame turned
 * 90° (the normal portrait case) with no code in it (most frames) is read well inside one frame's time, and never
 * copies the whole frame: only the guide band is copied, into an array kept between frames.
 */
class BarcodeFrameCostTest {
    private val w = 1280
    private val h = 720
    private val stride = 1280 + 64
    private val reader = BarcodeReader()

    /** A miss frame: light noise, no code, rows [stride] apart (as most phones pad them). */
    private val miss = ByteArray(stride * h).also { val r = Random(11); for (i in it.indices) it[i] = (180 + r.nextInt(-20, 21)).toByte() }

    private fun readMiss() = reader.read(miss, w, h, rowStride = stride, rotationDegrees = 90, alternate = true)

    @Test fun aMissFrameStaysUnderFortyMilliseconds() {
        repeat(20) { assertNull(readMiss()) }
        val times = LongArray(31) {
            val t0 = System.nanoTime()
            readMiss()
            System.nanoTime() - t0
        }
        times.sort()
        val medianMs = times[times.size / 2] / 1_000_000.0
        println("barcode miss frame: median %.2f ms".format(medianMs))
        assertTrue(medianMs < 40.0, "median $medianMs ms for a 1280×720 rot-90 miss frame")
    }

    @Test fun aMissFrameAllocatesNoFullFrameCopy() {
        // HotSpot's per-thread allocation counter, by reflection (Android's API surface has no java.lang.management).
        val allocated: () -> Long = runCatching {
            val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
            val method = Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
            val id = Thread.currentThread().id
            val f = { method.invoke(bean, id) as Long }
            f().also { require(it >= 0) }
            f
        }.getOrNull() ?: return
        repeat(10) { readMiss() } // the band array is made once
        val before = allocated()
        repeat(20) { readMiss() }
        val perFrame = (allocated() - before) / 20
        println("barcode miss frame: $perFrame bytes allocated")
        assertTrue(perFrame < w * h / 4, "$perFrame bytes per frame; a full-frame copy is ${w * h}")
    }

    @Test fun alternatingReadsAPackHeldAcrossOnEveryOtherFrameAndThenEveryFrame() {
        // The pack turned 90° on screen (bars horizontal), sensor turned 90°: the across pass finds it, then sticks.
        val shown = frame(EAN13, BarcodeFormat.EAN_13, w = 720, h = 1280, moduleW = 3).rotate90() // 1280×720 upright, bars across
        val upright = Luma(shown.bytes, shown.width, shown.height)
        var sensor = upright
        repeat(3) { sensor = sensor.rotate90() } // what a sensor turned 90° delivers
        val r = BarcodeReader()
        val reads = (1..4).map { r.read(sensor.bytes, sensor.width, sensor.height, rotationDegrees = 90, band = BarcodeReader.Band.WHOLE, alternate = true) }
        assertNull(reads[0], "frame 1 tries along only")
        assertEquals(listOf(EAN13, EAN13, EAN13), reads.drop(1), "then across, which is tried first from then on")
    }

    @Test fun bandFromTheGuideBoxOnScreen() {
        // A 1080×2400 screen showing a 720×1280 upright frame (FILL_CENTER: scaled 1.875, 75 px cut at each side).
        val box = BarcodeReader.Box(left = 90f, top = 600f, right = 990f, bottom = 1014f)
        val b = BarcodeReader.Band.fromView(box, 1080f, 2400f, 720, 1280, marginX = 0f, marginY = 0f)
        val scale = 2400f / 1280f
        val offX = (1080f - 720 * scale) / 2
        assertEquals((90f - offX) / scale / 720, b.left, 1e-4f)
        assertEquals(600f / scale / 1280, b.top, 1e-4f)
        assertEquals((990f - offX) / scale / 720, b.right, 1e-4f)
        assertEquals(1014f / scale / 1280, b.bottom, 1e-4f)
        // Margins grow it, and it never leaves the frame.
        val m = BarcodeReader.Band.fromView(box, 1080f, 2400f, 720, 1280)
        assertTrue(m.top < b.top && m.bottom > b.bottom && m.left >= 0f && m.right <= 1f)
        // Unknown sizes: the centred default.
        assertEquals(BarcodeReader.Band.GUIDE, BarcodeReader.Band.fromView(box, 0f, 0f, 720, 1280))
    }

    @Test fun aCodeOutsideTheBandIsNotRead() {
        // The band is the box: a second pack low in the frame (behind the panel) isn't read.
        val f = frame(EAN13, BarcodeFormat.EAN_13) // code in rows 270..450 of 720
        assertNull(reader.read(f.bytes, f.width, f.height, band = BarcodeReader.Band(0.05f, 0f, 0.95f, 0.3f)))
        assertEquals(EAN13, reader.read(f.bytes, f.width, f.height, band = BarcodeReader.Band(0.05f, 0.3f, 0.95f, 0.7f)))
    }

    @Test fun theBandMapsThroughEveryRotation() {
        // A band in the top half of the upright picture finds a code drawn there, whatever way the sensor is turned.
        val shown = Luma(ByteArray(1280 * 720) { 0xE6.toByte() }, 1280, 720)
        val code = frame(EAN13, BarcodeFormat.EAN_13, h = 360)
        System.arraycopy(code.bytes, 0, shown.bytes, 0, code.bytes.size) // code in the top half
        val top = BarcodeReader.Band(0.05f, 0.05f, 0.95f, 0.45f)
        val bottom = BarcodeReader.Band(0.05f, 0.55f, 0.95f, 0.95f)
        for (rot in listOf(0, 90, 180, 270)) {
            var sensor = shown
            repeat((360 - rot) % 360 / 90) { sensor = sensor.rotate90() }
            assertEquals(EAN13, BarcodeReader().read(sensor.bytes, sensor.width, sensor.height, rotationDegrees = rot, band = top), "rotation $rot, top")
            assertNull(BarcodeReader().read(sensor.bytes, sensor.width, sensor.height, rotationDegrees = rot, band = bottom), "rotation $rot, bottom")
        }
    }

    @Test fun packHeldAcrossTheProductionGuideBand() {
        // Code review #10: the across pass with the band the app uses, not the whole frame.
        val shown = frame(EAN13, BarcodeFormat.EAN_13, w = 720, h = 1280, moduleW = 3).rotate90()
        assertEquals(EAN13, BarcodeReader().read(shown.bytes, shown.width, shown.height, band = BarcodeReader.Band.GUIDE))
    }
}
