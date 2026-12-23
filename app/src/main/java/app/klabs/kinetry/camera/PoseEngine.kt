package app.klabs.kinetry.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import app.klabs.kinetry.core.pose.Landmark
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import java.nio.ByteBuffer

/**
 * MediaPipe Pose Landmarker (lite, bundled in the APK, research-pose.md §2) in LIVE_STREAM mode, one
 * pose, segmentation off, on the CPU or on the graphics chip (MediaPipe's GPU delegate, which ships in
 * tasks-vision itself: no other library). Which one, and the fallback to the CPU, is [ProcessorSwitch]'s
 * job. Results go to [pipeline] (from MediaPipe's own thread); landmarks keep the image's anatomical
 * sides (the bitmap is never mirrored).
 *
 * MediaPipe's usage metrics are blocked by the download-only network layers (docs/diet-plan.md §7); until
 * real-phone check 26 confirms it, the privacy drafts treat them as possibly sent.
 */
class MediaPipeLandmarker private constructor(private val landmarker: PoseLandmarker) : Landmarker<Bitmap> {
    override fun detectAsync(input: Bitmap, timestampMs: Long) {
        landmarker.detectAsync(BitmapImageBuilder(input).build(), timestampMs)
    }

    override fun close() = landmarker.close()

    companion object {
        const val MODEL = "models/pose_landmarker_lite.task"

        /** Confidence thresholds (research-pose.md §3: MediaPipe's defaults, 0.5 each). */
        const val MIN_DETECTION = 0.5f
        const val MIN_PRESENCE = 0.5f
        const val MIN_TRACKING = 0.5f

        /**
         * Creates the landmarker for [pipeline] on [processor]. Throws when the phone can't run it there
         * (no usable GPU, a broken model file): [ProcessorSwitch] then tries the CPU, and if that fails too,
         * the screen offers to log by hand.
         * Frame timestamps are [SystemClock.uptimeMillis] when the frame was handed over, so the
         * inference time is the time since then.
         */
        fun create(context: Context, pipeline: CoachPipeline<Bitmap>, processor: Processor = Processor.CPU): MediaPipeLandmarker {
            // The answers name this detector, so the pipeline can tell them from a replaced one's.
            var self: MediaPipeLandmarker? = null
            fun build(delegate: Delegate): PoseLandmarker {
                val base = BaseOptions.builder().setModelAssetPath(MODEL).setDelegate(delegate).build()
                val options = PoseLandmarker.PoseLandmarkerOptions.builder()
                    .setBaseOptions(base)
                    .setRunningMode(RunningMode.LIVE_STREAM)
                    .setNumPoses(1)
                    .setMinPoseDetectionConfidence(MIN_DETECTION)
                    .setMinPosePresenceConfidence(MIN_PRESENCE)
                    .setMinTrackingConfidence(MIN_TRACKING)
                    .setOutputSegmentationMasks(false)
                    .setResultListener { result, image ->
                        val ts = result.timestampMs()
                        val pose = result.landmarks().firstOrNull()
                        val lms = pose?.map { l ->
                            Landmark(l.x(), l.y(), l.z(), l.visibility().orElse(0f), l.presence().orElse(0f))
                        }.orEmpty()
                        pipeline.onResult(PoseResult(ts, lms, image.width, image.height, SystemClock.uptimeMillis() - ts), self)
                    }
                    .setErrorListener { e -> pipeline.onError(e, self) }
                    .build()
                return PoseLandmarker.createFromOptions(context, options)
            }
            return MediaPipeLandmarker(build(if (processor == Processor.GPU) Delegate.GPU else Delegate.CPU)).also { self = it }
        }
    }
}

/**
 * CameraX analyzer: turns each RGBA frame upright (rotating by the frame's rotationDegrees, never
 * mirroring) and offers it to the [pipeline], which drops it while a detection is running. The proxy is
 * always closed, and a frame that can't be converted is reported and dropped, never thrown. Bitmaps are
 * reused frame to frame. That is safe even when the pipeline's busy timeout lets a second detection start
 * before the first answered: MediaPipe copies the bitmap's pixels into its own packet synchronously,
 * inside detectAsync (BitmapImageBuilder → createRgbaImage → memcpy), so a later frame written into the
 * same bitmap can't change a detection in flight. Runs on the analysis executor (one thread).
 */
class PoseAnalyzer(private val pipeline: CoachPipeline<Bitmap>) : ImageAnalysis.Analyzer {
    private var raw: Bitmap? = null
    private var packed: ByteBuffer? = null
    private var upright: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()
    private var canvas: Canvas? = null
    private var canvasFor: Bitmap? = null
    private var lastTs = 0L

    override fun analyze(image: ImageProxy) {
        image.use { proxy ->
            val now = SystemClock.uptimeMillis()
            val ts = if (now <= lastTs) lastTs + 1 else now
            if (pipeline.offer(ts) { convert(proxy) }) lastTs = ts
        }
    }

    private fun convert(proxy: ImageProxy): Bitmap? {
        val w = proxy.width
        val h = proxy.height
        val plane = proxy.planes.firstOrNull() ?: return null
        val src = if (plane.pixelStride == 4 && plane.rowStride == w * 4) {
            val b = raw?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { raw = it }
            plane.buffer.rewind()
            b.copyPixelsFromBuffer(plane.buffer)
            b
        } else if (plane.pixelStride == 4 && plane.rowStride > w * 4) {
            // Padded rows: copy each row's pixels into a reused packed buffer, then into the reused bitmap
            // (toBitmap() would allocate a new bitmap every frame).
            val need = w * 4 * h
            val dst = packed?.takeIf { it.capacity() == need } ?: ByteBuffer.allocateDirect(need).also { packed = it }
            RgbaRows.pack(plane.buffer, plane.rowStride, w * 4, h, dst)
            val b = raw?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { raw = it }
            b.copyPixelsFromBuffer(dst)
            b
        } else {
            proxy.toBitmap()
        }
        val rot = ViewMapper.normalise(proxy.imageInfo.rotationDegrees)
        if (rot == 0) return src
        val (uw, uh) = ViewMapper.uprightSize(w, h, rot)
        val out = upright?.takeIf { it.width == uw && it.height == uh } ?: Bitmap.createBitmap(uw, uh, Bitmap.Config.ARGB_8888).also { upright = it }
        matrix.reset()
        matrix.postRotate(rot.toFloat())
        when (rot) {
            90 -> matrix.postTranslate(h.toFloat(), 0f)
            180 -> matrix.postTranslate(w.toFloat(), h.toFloat())
            270 -> matrix.postTranslate(0f, w.toFloat())
        }
        val c = canvas?.takeIf { canvasFor === out } ?: Canvas(out).also { canvas = it; canvasFor = out }
        c.drawBitmap(src, matrix, paint)
        return out
    }
}

/** Packs RGBA rows that the camera padded to a longer stride into a tight buffer, without allocating. */
object RgbaRows {
    /**
     * Copies [rows] rows of [rowBytes] bytes, [rowStride] bytes apart in [src] (the last row may stop
     * short of a full stride), into [dst], which is then flipped for reading from 0. [src]'s own position
     * and limit are left as they were.
     */
    fun pack(src: ByteBuffer, rowStride: Int, rowBytes: Int, rows: Int, dst: ByteBuffer) {
        require(rowStride >= rowBytes && dst.capacity() >= rowBytes * rows) { "buffer too small" }
        dst.clear()
        val s = src.duplicate()
        for (y in 0 until rows) {
            val start = y * rowStride
            s.clear()
            s.position(start)
            s.limit(start + rowBytes)
            dst.put(s)
        }
        dst.flip()
    }
}
