package app.klabs.kinetry.diet.d4

import android.graphics.ImageFormat
import androidx.camera.core.ImageInfo
import androidx.camera.core.ImageProxy
import app.klabs.kinetry.diet.barcode.BarcodeAnalyzer
import app.klabs.kinetry.diet.barcode.Luma
import app.klabs.kinetry.diet.d4.BarcodeDecodeTest.Companion.EAN13
import app.klabs.kinetry.diet.d4.BarcodeDecodeTest.Companion.UPCA
import app.klabs.kinetry.diet.d4.BarcodeDecodeTest.Companion.frame
import com.google.zxing.BarcodeFormat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tester's checks of the CameraX analyzer (D4a, docs/diet-plan.md §9.5, code review must-fix #1 and #10): a code
 * is handed over once, reading pauses while the result is up, the same pack still in view after Add or Dismiss
 * doesn't reopen it, and every frame is closed on every path. Frames are fake [ImageProxy]s holding a drawn code.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TesterBarcodeAnalyzerTest {
    private var now = 0L
    private var closed = 0
    private var made = 0
    private val codes = mutableListOf<String>()
    private var onClock: () -> Unit = {}
    private val analyzer = BarcodeAnalyzer(onCode = { codes += it }, clock = { onClock(); now })

    private val blank = Luma(ByteArray(1280 * 720) { 0xE6.toByte() }, 1280, 720)
    private val packA = frame(EAN13, BarcodeFormat.EAN_13)
    private val packB = frame(UPCA, BarcodeFormat.UPC_A)

    /** A YUV frame whose Y plane is [l] (rows [stride] apart); [planes] false gives a frame with no planes. */
    private fun image(l: Luma, stride: Int = l.width, planes: Boolean = true): ImageProxy {
        made++
        val y = if (stride == l.width) l.bytes else ByteArray(stride * l.height).also { out ->
            for (row in 0 until l.height) System.arraycopy(l.bytes, row * l.width, out, row * stride, l.width)
        }
        val loader = javaClass.classLoader
        val plane = Proxy.newProxyInstance(loader, arrayOf<Class<*>>(ImageProxy.PlaneProxy::class.java)) { _, m, _ ->
            when (m.name) {
                "getBuffer" -> ByteBuffer.wrap(y)
                "getRowStride" -> stride
                "getPixelStride" -> 1
                else -> null
            }
        } as ImageProxy.PlaneProxy
        val info = Proxy.newProxyInstance(loader, arrayOf<Class<*>>(ImageInfo::class.java)) { _, m, _ ->
            when (m.name) {
                "getRotationDegrees" -> 0
                "getTimestamp" -> now * 1_000_000
                else -> null
            }
        } as ImageInfo
        return Proxy.newProxyInstance(loader, arrayOf<Class<*>>(ImageProxy::class.java)) { self, m, args ->
            when (m.name) {
                "close" -> { closed++; null }
                "getWidth" -> l.width
                "getHeight" -> l.height
                "getFormat" -> ImageFormat.YUV_420_888
                "getPlanes" -> if (planes) arrayOf(plane) else emptyArray<ImageProxy.PlaneProxy>()
                "getImageInfo" -> info
                "hashCode" -> System.identityHashCode(self)
                "equals" -> self === args?.get(0)
                "toString" -> "frame"
                else -> null
            }
        } as ImageProxy
    }

    /** Feeds [l] every 50 ms (about 20 fps with KEEP_ONLY_LATEST) for [ms]. */
    private fun hold(l: Luma, ms: Long) {
        val end = now + ms
        while (now < end) {
            analyzer.analyze(image(l))
            now += 50
        }
    }

    @Test fun aCodeIsHandedOverOnceAndReadingPauses() {
        hold(packA, 100)
        assertEquals(listOf(EAN13), codes, "read twice, handed over once")
        assertTrue(analyzer.paused, "reading pauses while the result is on screen")
        hold(packA, 1_000)
        hold(packB, 500)
        assertEquals(listOf(EAN13), codes, "nothing more while paused")
        assertEquals(made, closed, "every frame is closed, paused or not")
    }

    @Test fun theSamePackStillInViewAfterResumeDoesNotReopen() {
        hold(packA, 100)
        assertEquals(1, codes.size)
        // Add or Dismiss on the sheet: BarcodeRoute resumes reading while the pack is still in front of the camera.
        analyzer.paused = false
        hold(packA, 900)
        assertEquals(listOf(EAN13), codes, "the pack just handled must not open again while it stays in view")
    }

    @Test fun afterThePackLeavesTheViewItCanBeScannedAgain() {
        hold(packA, 100)
        analyzer.paused = false
        hold(blank, 1_200)
        hold(packA, 100)
        assertEquals(listOf(EAN13, EAN13), codes, "a second pack of the same product, brought in after a gap, is read")
    }

    @Test fun anotherPackAfterResumeIsReadAtOnce() {
        hold(packA, 100)
        analyzer.paused = false
        hold(packB, 100)
        assertEquals(listOf(EAN13, UPCA), codes)
        assertEquals(made, closed)
    }

    @Test fun oneReadBeforeThePauseAndOneAfterResumeDoNotConfirm() {
        // A read in flight before a typed look-up paused the scan must not combine with one after resume.
        analyzer.analyze(image(packB))
        now += 50
        analyzer.paused = true
        hold(packB, 200)
        analyzer.paused = false
        analyzer.analyze(image(packB))
        now += 50
        assertTrue(codes.isEmpty(), "the consensus starts again on resume: $codes")
        analyzer.analyze(image(packB))
        assertEquals(listOf(UPCA), codes)
    }

    @Test fun framesWithoutPlanesOrWithStridePaddingAreClosedAndSafe() {
        analyzer.analyze(image(packA, planes = false))
        analyzer.analyze(image(packA, planes = false))
        assertTrue(codes.isEmpty())
        // Row stride wider than the width (most phones): still read, still closed.
        analyzer.analyze(image(packA, stride = 1280 + 64))
        now += 50
        analyzer.analyze(image(packA, stride = 1280 + 64))
        assertEquals(listOf(EAN13), codes)
        // A tiny frame (some HALs report odd sizes) reads nothing and doesn't throw.
        analyzer.paused = false
        analyzer.analyze(image(Luma(ByteArray(4) { 0x40 }, 2, 2)))
        assertEquals(made, closed)
    }

    @Test fun pausedBeforeTheFirstFrameReadsNothing() {
        analyzer.paused = true
        hold(packA, 500)
        assertTrue(codes.isEmpty())
        assertEquals(made, closed)
    }

    // ---- Fixer's checks (code review #5, #6; real-phone check 49's frame time) ----

    @Test fun aPauseWhileTheConfirmingFrameIsReadHandsNothingOver() {
        // A typed look-up pauses reading while a frame is in flight: the read must not open a second lookup.
        analyzer.analyze(image(packA))
        now += 50
        onClock = { analyzer.paused = true }
        analyzer.analyze(image(packA))
        assertTrue(codes.isEmpty(), "paused between the read and the hand-over: $codes")
        assertEquals(made, closed)
    }

    @Test fun afterCloseNoFrameIsReadAndNothingIsHandedOver() {
        analyzer.analyze(image(packA))
        now += 50
        analyzer.close()
        assertTrue(analyzer.closed)
        hold(packA, 300)
        assertTrue(codes.isEmpty())
        assertEquals(made, closed, "frames are still closed after the screen goes")
    }

    @Test fun theGuideBoxLimitsWhatIsRead() {
        // A 1280×720 view showing the frame 1:1, the box over the top quarter: the pack in the middle isn't read.
        analyzer.guide = BarcodeAnalyzer.Guide(app.klabs.kinetry.diet.barcode.BarcodeReader.Box(64f, 20f, 1216f, 160f), 1280f, 720f)
        hold(packA, 300)
        assertTrue(codes.isEmpty(), "outside the box: $codes")
        analyzer.guide = BarcodeAnalyzer.Guide(app.klabs.kinetry.diet.barcode.BarcodeReader.Box(64f, 280f, 1216f, 440f), 1280f, 720f)
        hold(packA, 100)
        assertEquals(listOf(EAN13), codes)
    }

    @Test fun eachFrameReportsItsReadTime() {
        val times = mutableListOf<Long>()
        val timed = BarcodeAnalyzer(onCode = {}, clock = { now }, onFrameNanos = { times += it })
        timed.analyze(image(blank))
        timed.analyze(image(packA))
        assertEquals(2, times.size)
        assertTrue(times.all { it > 0 })
    }
}
