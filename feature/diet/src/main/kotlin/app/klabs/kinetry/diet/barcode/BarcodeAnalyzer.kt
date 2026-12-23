package app.klabs.kinetry.diet.barcode

import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

/**
 * CameraX analysis for the barcode screen (docs/diet-plan.md §9.5): the Y plane of each YUV_420_888 frame
 * (keep only the latest) goes through [BarcodeReader]; a code read twice ([BarcodeConsensus]) is handed to
 * [onCode] once, on the analysis thread. The frame is closed at once and nothing of it is kept or sent.
 * [paused] stops reading while a result is on screen.
 */
class BarcodeAnalyzer(
    private val onCode: (String) -> Unit,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) : ImageAnalysis.Analyzer {
    private val reader = BarcodeReader()
    private val consensus = BarcodeConsensus()
    private var buffer = ByteArray(0)

    /** Set from any thread; the consensus is reset on the analysis thread when reading resumes. */
    @Volatile var paused: Boolean = false
        set(value) {
            if (!value) resume = true
            field = value
        }
    @Volatile private var resume = false

    override fun analyze(image: ImageProxy) {
        image.use { frame ->
            if (paused) return
            if (resume) { resume = false; consensus.reset() }
            val plane = frame.planes.firstOrNull() ?: return
            val data = plane.buffer.apply { rewind() }
            val size = data.remaining()
            if (buffer.size != size) buffer = ByteArray(size)
            data.get(buffer, 0, size)
            val width = frame.width
            val height = frame.height
            val stride = plane.rowStride
            // The last row may be shorter than the stride; pad the copy so every row can be read.
            val y = if (size >= stride * height) buffer else buffer.copyOf(stride * height)
            val code = runCatching { reader.read(y, width, height, stride, frame.imageInfo.rotationDegrees) }.getOrNull()
            consensus.offer(code, clock())?.let { paused = true; onCode(it) }
        }
    }
}
