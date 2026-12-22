package app.klabs.kinetry.camera

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import androidx.camera.core.ImageInfo
import androidx.camera.core.ImageProxy
import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.ui.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.Executor
import kotlin.math.abs

/**
 * M3 tester: the CameraX analyzer in front of the pipeline. Timestamps handed to the detector must be
 * strictly increasing (MediaPipe's LIVE_STREAM throws otherwise), every frame must be closed, and the
 * upright bitmap must be the sensor image turned the way [ViewMapper] assumes, for every rotation.
 *
 * The camera frames are dynamic proxies of [ImageProxy] holding an RGBA buffer, so no camera is needed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PoseAnalyzerTest {
    /** What the detector was given. */
    private class Recorder(private val p: CoachPipeline<Bitmap>) : Landmarker<Bitmap> {
        val timestamps = ArrayList<Long>()
        val sizes = ArrayList<Pair<Int, Int>>()
        var copy: Bitmap? = null
        var answer = true
        override fun detectAsync(input: Bitmap, timestampMs: Long) {
            require(timestampMs > (timestamps.lastOrNull() ?: Long.MIN_VALUE)) { "timestamp $timestampMs not after ${timestamps.lastOrNull()}" }
            timestamps += timestampMs
            sizes += input.width to input.height
            // Copy, as MediaPipe does when it builds its input packet.
            copy = input.copy(Bitmap.Config.ARGB_8888, false)
            if (answer) p.onResult(PoseResult(timestampMs, emptyList(), input.width, input.height, 5))
        }
        override fun close() = Unit
    }

    /** A fake camera frame: [w] × [h] RGBA pixels from [color], [rotation]°; [toBitmap] for padded rows. */
    private class Frame(
        val w: Int, val h: Int, val rotation: Int, val rowPad: Int = 0,
        val color: (Int, Int) -> Int, val toBitmap: (() -> Bitmap)? = null,
        /** Reported pixel stride: anything but 4 is a layout only CameraX's own conversion handles. */
        val pixelStride: Int = 4,
    ) {
        var closed = 0

        fun proxy(): ImageProxy {
            val stride = w * 4 + rowPad
            val buf = ByteBuffer.allocateDirect(stride * h)
            for (y in 0 until h) for (x in 0 until w) {
                val c = color(x, y)
                buf.position(y * stride + x * 4)
                buf.put(Color.red(c).toByte()).put(Color.green(c).toByte()).put(Color.blue(c).toByte()).put(Color.alpha(c).toByte())
            }
            buf.rewind()
            val plane = Proxy.newProxyInstance(ImageProxy::class.java.classLoader, arrayOf(ImageProxy.PlaneProxy::class.java)) { self, m, args ->
                when (m.name) {
                    "getRowStride" -> stride
                    "getPixelStride" -> pixelStride
                    "getBuffer" -> buf
                    else -> basics(self, m, args)
                }
            } as ImageProxy.PlaneProxy
            val info = Proxy.newProxyInstance(ImageProxy::class.java.classLoader, arrayOf(ImageInfo::class.java)) { self, m, args ->
                when (m.name) {
                    "getRotationDegrees" -> rotation
                    "getTimestamp" -> 0L
                    else -> basics(self, m, args)
                }
            } as ImageInfo
            return Proxy.newProxyInstance(ImageProxy::class.java.classLoader, arrayOf(ImageProxy::class.java)) { self, m, args ->
                when (m.name) {
                    "close" -> { closed++; null }
                    "getWidth" -> w
                    "getHeight" -> h
                    "getFormat" -> android.graphics.PixelFormat.RGBA_8888
                    "getPlanes" -> arrayOf(plane)
                    "getImageInfo" -> info
                    "toBitmap" -> (toBitmap ?: error("toBitmap not expected"))()
                    else -> basics(self, m, args)
                }
            } as ImageProxy
        }

        companion object {
            fun basics(self: Any, m: Method, args: Array<Any?>?): Any? = when (m.name) {
                "hashCode" -> System.identityHashCode(self)
                "equals" -> self === args?.get(0)
                "toString" -> "fake ${m.declaringClass.simpleName}"
                else -> when (m.returnType) {
                    Int::class.javaPrimitiveType -> 0
                    Long::class.javaPrimitiveType -> 0L
                    Boolean::class.javaPrimitiveType -> false
                    Float::class.javaPrimitiveType -> 0f
                    else -> null
                }
            }
        }
    }

    private fun pipeline(): CoachPipeline<Bitmap> {
        val spec = TestData.repo.exercise("squat")!!.camera!!
        return CoachPipeline(Coaches.session(spec), Executor { it.run() }, SystemClock::uptimeMillis)
    }

    private fun grey(x: Int, y: Int) = Color.rgb(100, 100, 100)

    @Test fun timestampsStrictlyIncreaseEvenWhenFramesShareAMillisecond() {
        val p = pipeline()
        val d = Recorder(p)
        p.attach(d)
        val a = PoseAnalyzer(p)
        // The clock is frozen: five frames in the same millisecond.
        repeat(5) { a.analyze(Frame(8, 6, 0, color = ::grey).proxy()) }
        ShadowSystemClock.advanceBy(Duration.ofMillis(33))
        repeat(3) { a.analyze(Frame(8, 6, 0, color = ::grey).proxy()) }
        assertEquals(8, d.timestamps.size)
        assertTrue("${d.timestamps}", d.timestamps.zipWithNext().all { (x, y) -> y > x })
        // A bumped timestamp never runs far ahead of the clock.
        assertTrue(d.timestamps.last() - SystemClock.uptimeMillis() <= 8)
    }

    @Test fun droppedFramesDoNotUseUpTimestampsAndAreStillClosed() {
        val p = pipeline()
        val d = Recorder(p).apply { answer = false }
        p.attach(d)
        val a = PoseAnalyzer(p)
        val frames = List(6) { Frame(8, 6, 0, color = ::grey) }
        a.analyze(frames[0].proxy())
        // Busy: these are dropped (the detector hasn't answered).
        for (f in frames.subList(1, 4)) { ShadowSystemClock.advanceBy(Duration.ofMillis(33)); a.analyze(f.proxy()) }
        assertEquals(1, d.timestamps.size)
        assertEquals(3, p.dropped)
        // The detector answers; the next frame goes through with a later timestamp.
        p.onResult(PoseResult(d.timestamps[0], emptyList(), 8, 6, 5))
        d.answer = true
        ShadowSystemClock.advanceBy(Duration.ofMillis(33))
        a.analyze(frames[4].proxy())
        a.analyze(frames[5].proxy())
        assertEquals(3, d.timestamps.size)
        assertTrue(d.timestamps.zipWithNext().all { (x, y) -> y > x })
        assertTrue("every frame closed once: ${frames.map { it.closed }}", frames.all { it.closed == 1 })
    }

    @Test fun framesAreClosedWhenThereIsNoDetector() {
        val p = pipeline()
        val a = PoseAnalyzer(p)
        val f = Frame(8, 6, 0, color = ::grey)
        a.analyze(f.proxy())
        assertEquals(1, f.closed)
    }

    /**
     * A colour unique to each pixel of an 8×6 frame. Red and blue carry the same value: Robolectric's
     * host graphics lay ARGB_8888 out as BGRA (a phone uses RGBA, as CameraX's buffer is), and this test
     * is about where pixels land, not channel order.
     */
    private fun unique(x: Int, y: Int) = Color.rgb(20 + x * 25, 20 + y * 30, 20 + x * 25)

    private fun near(a: Int, b: Int) =
        abs(Color.red(a) - Color.red(b)) <= 3 && abs(Color.green(a) - Color.green(b)) <= 3 && abs(Color.blue(a) - Color.blue(b)) <= 3

    @Test fun everyRotationTurnsTheImageTheWayTheOverlayAssumes() {
        val w = 8
        val h = 6
        for (rot in listOf(0, 90, 180, 270)) {
            val p = pipeline()
            val d = Recorder(p)
            p.attach(d)
            ShadowSystemClock.advanceBy(Duration.ofMillis(40))
            PoseAnalyzer(p).analyze(Frame(w, h, rot, color = ::unique).proxy())
            val out = d.copy!!
            val (uw, uh) = ViewMapper.uprightSize(w, h, rot)
            assertEquals("rot $rot size", uw to uh, out.width to out.height)
            // Each sensor pixel lands where ViewMapper.upright says (so landmarks and overlay agree).
            val m = ViewMapper(w, h, rot, 100f, 100f, mirror = false)
            for (y in 0 until h) for (x in 0 until w) {
                val (ux, uy) = m.upright((x + 0.5f) / w, (y + 0.5f) / h)
                val px = (ux * uw).toInt().coerceIn(0, uw - 1)
                val py = (uy * uh).toInt().coerceIn(0, uh - 1)
                val got = out.getPixel(px, py)
                assertTrue("rot $rot: sensor ($x,$y) should be at ($px,$py): want ${Integer.toHexString(unique(x, y))} got ${Integer.toHexString(got)}", near(unique(x, y), got))
            }
        }
    }

    @Test fun paddedRowsArePackedWithoutCameraXsAllocatingConversion() {
        // X5: rows padded past width × 4 are copied row by row into the reused bitmap; toBitmap() is never called.
        val p = pipeline()
        val d = Recorder(p)
        p.attach(d)
        val a = PoseAnalyzer(p)
        for (k in 0 until 2) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(33))
            val f = Frame(8, 6, 0, rowPad = 16, color = ::unique)
            a.analyze(f.proxy())
            assertEquals(1, f.closed)
        }
        assertEquals(2, d.timestamps.size)
        val got = d.copy!!
        for (y in 0 until 6) for (x in 0 until 8) {
            assertTrue("($x,$y): want ${Integer.toHexString(unique(x, y))} got ${Integer.toHexString(got.getPixel(x, y))}", near(unique(x, y), got.getPixel(x, y)))
        }
    }

    @Test fun anOddPixelStrideFallsBackToCameraXsOwnConversion() {
        val p = pipeline()
        val d = Recorder(p)
        p.attach(d)
        var used = 0
        val f = Frame(8, 6, 0, rowPad = 16, color = ::grey, pixelStride = 8, toBitmap = {
            used++
            Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        })
        PoseAnalyzer(p).analyze(f.proxy())
        assertEquals(1, used)
        assertEquals(Color.RED, d.copy!!.getPixel(3, 3))
        assertEquals(1, f.closed)
    }

    @Test fun aFrameThatCannotBeConvertedIsStillClosed() {
        val p = pipeline()
        p.attach(Recorder(p))
        val f = Frame(8, 6, 0, rowPad = 16, color = ::grey, pixelStride = 8, toBitmap = { throw UnsupportedOperationException("format") })
        runCatching { PoseAnalyzer(p).analyze(f.proxy()) }
        assertEquals(1, f.closed)
    }
    @Test fun aFrameThatCannotBeConvertedDoesNotThrow() {
        val p = pipeline()
        p.attach(Recorder(p))
        val f = Frame(8, 6, 0, rowPad = 16, color = ::grey, pixelStride = 8, toBitmap = { throw UnsupportedOperationException("format") })
        val r = runCatching { PoseAnalyzer(p).analyze(f.proxy()) }
        assertTrue("analyze threw ${r.exceptionOrNull()}", r.isSuccess)
    }

    @Test fun sizeChangesMidStreamReallocateTheBitmaps() {
        // A flip or a rotation can change the analysis size between frames.
        val p = pipeline()
        val d = Recorder(p)
        p.attach(d)
        val a = PoseAnalyzer(p)
        val shapes = listOf(Triple(8, 6, 0), Triple(8, 6, 90), Triple(6, 8, 0), Triple(12, 4, 270), Triple(8, 6, 180))
        for ((w, h, rot) in shapes) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(33))
            a.analyze(Frame(w, h, rot, color = ::unique).proxy())
        }
        assertEquals(shapes.map { (w, h, r) -> ViewMapper.uprightSize(w, h, r) }, d.sizes)
    }
}
