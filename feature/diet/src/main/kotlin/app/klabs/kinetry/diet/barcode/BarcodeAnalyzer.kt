package app.klabs.kinetry.diet.barcode

import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

/**
 * CameraX analysis for the barcode screen (docs/diet-plan.md §9.5): the guide band of each YUV_420_888 frame's
 * Y plane (keep only the latest) goes through [BarcodeReader], read straight from the camera's buffer; a code
 * read twice ([BarcodeConsensus]) is handed to [onCode] once, on the analysis thread. The frame is closed at once
 * and nothing of it is kept or sent.
 *
 * [paused] stops reading while a result or the number sheet is on screen. When reading resumes, the code just
 * handled is ignored until it has been out of view (frames with no read or another code) for [goneMs], so the
 * pack still in front of the camera after Add or Dismiss doesn't open again. [guide] is the on-screen guide box,
 * so only the part of the picture inside it is read. [onFrameNanos] reports each frame's read time (debug log).
 */
class BarcodeAnalyzer(
    private val onCode: (String) -> Unit,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val goneMs: Long = 1_000,
    private val onFrameNanos: ((Long) -> Unit)? = null,
) : ImageAnalysis.Analyzer {
    private val reader = BarcodeReader()
    private val consensus = BarcodeConsensus()

    /** Set from any thread; the consensus is reset on the analysis thread when reading resumes. */
    @Volatile var paused: Boolean = false
        set(value) {
            if (!value && field) resume = true
            field = value
        }
    @Volatile private var resume = false

    /** The guide box as drawn over the preview (view pixels and the view's size); null: a centred band. */
    @Volatile var guide: Guide? = null

    /** True once the screen is gone: frames are closed unread and no code is handed over. */
    @Volatile var closed: Boolean = false
        private set

    /** The last code handed over, and when it was last seen (analysis thread only). */
    private var handled: String? = null
    private var handledSeenAt = 0L

    override fun analyze(image: ImageProxy) {
        image.use { frame ->
            if (closed || paused) return
            if (resume) {
                resume = false
                consensus.reset()
                // Out of view counts from now: the pack wasn't watched while the result was up.
                handledSeenAt = clock()
            }
            val plane = frame.planes.firstOrNull() ?: return
            val rotation = frame.imageInfo.rotationDegrees
            val turned = rotation % 180 != 0
            val uprightW = if (turned) frame.height else frame.width
            val uprightH = if (turned) frame.width else frame.height
            val band = guide?.let { BarcodeReader.Band.fromView(it.box, it.viewW, it.viewH, uprightW, uprightH) } ?: BarcodeReader.Band.GUIDE
            val t0 = System.nanoTime()
            var code = runCatching {
                reader.read(plane.buffer, frame.width, frame.height, plane.rowStride, rotation, band, alternate = true)
            }.getOrNull()
            onFrameNanos?.invoke(System.nanoTime() - t0)
            val now = clock()
            handled?.let { h ->
                when {
                    code == h && now - handledSeenAt < goneMs -> { handledSeenAt = now; code = null }
                    code == h -> handled = null
                    code == null && now - handledSeenAt >= goneMs -> handled = null
                }
            }
            val confirmed = consensus.offer(code, now) ?: return
            // A typed look-up or the screen closing may have paused reading while this frame was read.
            if (paused || closed) return
            handled = confirmed
            handledSeenAt = now
            paused = true
            onCode(confirmed)
        }
    }

    /** The screen is closing: no more reads or hand-overs. Any thread; then [clearBand] on the analysis thread. */
    fun close() {
        closed = true
    }

    /** Zeroes the band's bytes. Call on the analysis thread (or after it stops), never while a read may run. */
    fun clearBand() {
        reader.clear()
    }

    /** The guide box over the preview, in view pixels. */
    data class Guide(val box: BarcodeReader.Box, val viewW: Float, val viewH: Float)
}
