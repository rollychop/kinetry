package app.klabs.kinetry.diet.d4

import app.klabs.kinetry.core.diet.Gtin
import app.klabs.kinetry.diet.barcode.BarcodeConsensus
import app.klabs.kinetry.diet.barcode.BarcodeReader
import app.klabs.kinetry.diet.barcode.Luma
import app.klabs.kinetry.diet.d4.BarcodeDecodeTest.Companion.EAN13
import app.klabs.kinetry.diet.d4.BarcodeDecodeTest.Companion.EAN8
import app.klabs.kinetry.diet.d4.BarcodeDecodeTest.Companion.UPCA
import app.klabs.kinetry.diet.d4.BarcodeDecodeTest.Companion.blur
import app.klabs.kinetry.diet.d4.BarcodeDecodeTest.Companion.contrast
import app.klabs.kinetry.diet.d4.BarcodeDecodeTest.Companion.frame
import app.klabs.kinetry.diet.d4.BarcodeDecodeTest.Companion.noise
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tester's checks of the barcode reader (D4a, docs/diet-plan.md §9.5): it reads only retail codes, never returns a
 * wrong or partial number, and its double-read rule is not fooled or stalled by misreads.
 */
class TesterBarcodeDecodeTest {
    private val reader = BarcodeReader()
    private fun read(l: Luma): String? = reader.read(l.bytes, l.width, l.height)

    /** The read is the drawn number, or nothing: never a different number. */
    private fun assertRightOrNothing(expected: String, got: String?, what: String) =
        assertTrue(got == null || got == expected, "$what read $got, drawn $expected")

    @Test fun veryLowContrastNeverGivesAWrongNumber() {
        for ((dark, light) in listOf(100 to 140, 110 to 130, 118 to 126)) {
            assertRightOrNothing(EAN13, read(contrast(frame(EAN13, BarcodeFormat.EAN_13), dark, light)), "contrast $dark/$light")
        }
    }

    @Test fun lowContrastWithNoiseNeverGivesAWrongNumber() {
        for (seed in 1..6) {
            val f = noise(contrast(frame(EAN13, BarcodeFormat.EAN_13, moduleW = 3), 90, 150), amplitude = 30, seed = seed)
            assertRightOrNothing(EAN13, read(f), "seed $seed")
        }
    }

    @Test fun invertedCodeNeverGivesAWrongNumber() {
        // Light bars on a dark pack (foil). GS1 asks for dark on light; a read of it may fail, but never wrongly.
        val f = frame(EAN13, BarcodeFormat.EAN_13)
        val inv = Luma(ByteArray(f.bytes.size) { i -> (255 - f.at(i % f.width, i / f.width)).toByte() }, f.width, f.height)
        assertRightOrNothing(EAN13, read(inv), "inverted")
    }

    @Test fun aCodeCutOffIsNotRead() {
        // Only part of the bars inside the frame: no number, and never the digits of the visible half.
        val f = frame(EAN13, BarcodeFormat.EAN_13, moduleW = 6)
        for (keep in listOf(0.35, 0.5, 0.65)) {
            val cut = Luma(ByteArray(f.bytes.size) { i -> if (i % f.width < f.width * keep) f.bytes[i] else 0xE6.toByte() }, f.width, f.height)
            assertNull(read(cut), "keep $keep")
        }
    }

    @Test fun twoCodesInTheFrameGiveOneOfThemWhole() {
        // Two packs side by side vertically: whichever is read, it is one of the two numbers, never a mix.
        val other = "8906002460014".let { it.dropLast(1) + Gtin.checkDigit(it.dropLast(1)) }
        val a = frame(EAN13, BarcodeFormat.EAN_13, h = 360, moduleW = 3)
        val b = frame(other, BarcodeFormat.EAN_13, h = 360, moduleW = 3)
        val both = Luma(a.bytes + b.bytes, 1280, 720)
        val got = read(both)
        assertTrue(got == null || got == EAN13 || got == other, "read $got")
        // And with the guide band only, the code in the middle is preferred over none at all.
        val stacked = Luma(ByteArray(1280 * 720) { 0xE6.toByte() }.also { out ->
            val mid = frame(EAN13, BarcodeFormat.EAN_13, h = 360, moduleW = 3)
            System.arraycopy(mid.bytes, 0, out, 180 * 1280, mid.bytes.size)
        }, 1280, 720)
        assertEquals(EAN13, read(stacked))
    }

    @Test fun qrCodesAreIgnored() {
        // A QR code holding a barcode number (or a link) is not a product's barcode: nothing is read.
        for (content in listOf(EAN13, "https://example.com/8901058000290")) {
            val m = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 400, 400, mapOf(EncodeHintType.MARGIN to 1))
            val w = 1280
            val h = 720
            val bytes = ByteArray(w * h) { 0xE6.toByte() }
            val left = (w - m.width) / 2
            val top = (h - m.height) / 2
            for (y in 0 until m.height) for (x in 0 until m.width) if (m.get(x, y)) bytes[(top + y) * w + left + x] = 0x14
            assertNull(read(Luma(bytes, w, h)), content)
        }
    }

    @Test fun upcEInBothNumberSystemsIsExpanded() {
        for (ns in listOf('0', '1')) {
            val probe = Gtin.upcEToUpcA("${ns}4252610")!!
            val check = Gtin.checkDigit(probe.dropLast(1))
            val upcE = "${ns}425261$check"
            val got = read(frame(upcE, BarcodeFormat.UPC_E, moduleW = 6))
            assertEquals(Gtin.upcEToUpcA(upcE), got, "UPC-E $upcE")
        }
    }

    @Test fun ean13WithALeadingZeroIsFoundUnderItsOwnSpelling() {
        // A US product printed as EAN-13 (0 + UPC-A): whatever form the reader gives, the lookup tries the printed one.
        val printed = "0012345678905"
        val got = read(frame(printed, BarcodeFormat.EAN_13))
        assertTrue(got != null && printed in Gtin.candidates(got), "read $got")
    }

    @Test fun ean8IsNotReadAsAnotherLength() {
        assertEquals(EAN8, read(blur(frame(EAN8, BarcodeFormat.EAN_8, moduleW = 6), radius = 1)))
    }

    @Test fun isbnIsReadAsItsNumber() {
        // A book's barcode is an EAN-13 (978…): read as is, and the lookup then says not found.
        val isbn = "9780306406157"
        assertEquals(isbn, read(frame(isbn, BarcodeFormat.EAN_13)))
    }

    @Test fun oddFrameSizesDoNotCrash() {
        for ((w, h) in listOf(1 to 1, 2 to 3, 17 to 5, 640 to 1)) {
            assertNull(reader.read(ByteArray(w * h) { 0x40 }, w, h, rotationDegrees = 90))
        }
        // A plane longer than width × height (the stride's padding after the last row) is fine too.
        val f = frame(EAN13, BarcodeFormat.EAN_13)
        assertEquals(EAN13, reader.read(f.bytes + ByteArray(100), f.width, f.height))
    }

    @Test fun consensusIsNotFooledByTwoDifferentMisreads() {
        val c = BarcodeConsensus(windowMs = 1_500)
        assertNull(c.offer(EAN13, 0))
        assertNull(c.offer(UPCA, 50))
        assertNull(c.offer(EAN8, 100))
        assertNull(c.offer(UPCA.dropLast(1) + "6", 150))
    }

    @Ignore("BUG: one misread between two reads of the same code (A, B, A) is never accepted, though the KDoc says read twice within the window")
    @Test fun consensusAcceptsACodeReadTwiceAroundAMisread() {
        val c = BarcodeConsensus(windowMs = 1_500)
        assertNull(c.offer(EAN13, 0))
        assertNull(c.offer(UPCA, 40))
        assertEquals(EAN13, c.offer(EAN13, 80), "read twice within 1.5 s with one misread between")
    }

    @Ignore("BUG: a code that alternates with a misread every frame (A, B, A, B, …) is never accepted, however long the pack is held")
    @Test fun consensusDoesNotStallOnAlternatingMisreads() {
        val c = BarcodeConsensus(windowMs = 1_500)
        var accepted: String? = null
        var t = 0L
        repeat(60) { i ->
            val got = c.offer(if (i % 2 == 0) EAN13 else UPCA, t)
            if (got != null && accepted == null) accepted = got
            t += 50
        }
        assertEquals(EAN13, accepted, "3 s of a steady pack with every other frame misread")
    }

    @Test fun consensusWindowEdges() {
        val c = BarcodeConsensus(windowMs = 1_500)
        assertNull(c.offer(EAN13, 1_000))
        assertEquals(EAN13, c.offer(EAN13, 2_500), "exactly at the window counts")
        assertNull(c.offer(EAN13, 2_600))
        assertNull(c.offer(EAN13, 4_101), "just past the window doesn't")
        // A clock that goes back (not expected from elapsedRealtime) doesn't crash.
        c.reset()
        assertNull(c.offer(EAN13, 10_000))
        c.offer(EAN13, 9_000)
    }
}
