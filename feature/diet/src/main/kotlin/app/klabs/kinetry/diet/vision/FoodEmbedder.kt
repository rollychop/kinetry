package app.klabs.kinetry.diet.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imageembedder.ImageEmbedder
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/** Turns a photo into an embedding. Opened on the photo screen and closed when it leaves (like the pose model). */
interface FoodEmbedder : Closeable {
    /** [square] is [INPUT] × [INPUT], ARGB_8888. */
    fun embed(square: Bitmap): FloatArray

    companion object {
        const val INPUT = 224
    }
}

/**
 * MediaPipe's ImageEmbedder (tasks-vision, already in the app for the camera coach: no new native code) over the
 * downloaded TinyCLIP image tower (int8 and float16 weights), IMAGE mode on the CPU (XNNPACK), L2-normalised float
 * output. The model file is memory-mapped, not copied.
 */
class MediaPipeFoodEmbedder(context: Context, model: File) : FoodEmbedder {
    private val embedder: ImageEmbedder

    /**
     * Held for as long as [embedder] is open. MediaPipe hands this direct buffer to native code as a raw pointer and
     * keeps no Java reference to it; if it became unreachable, GC would unmap it under the running model (a crash
     * on a later [embed], most likely on low-RAM phones). Dropped only in [close].
     */
    @Volatile private var buffer: MappedByteBuffer?

    init {
        val mapped = RandomAccessFile(model, "r").use { raf -> raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length()) }
        buffer = mapped
        val options = ImageEmbedder.ImageEmbedderOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(mapped).setDelegate(Delegate.CPU).build())
            .setRunningMode(RunningMode.IMAGE)
            .setL2Normalize(true)
            .setQuantize(false)
            .build()
        embedder = ImageEmbedder.createFromOptions(context, options)
    }

    override fun embed(square: Bitmap): FloatArray {
        // Also a read of [buffer], so R8 can't drop the field as write-only.
        checkNotNull(buffer) { "the photo model is closed" }
        val image = BitmapImageBuilder(square).build()
        try {
            return embedder.embed(image).embeddingResult().embeddings()[0].floatEmbedding()
        } finally {
            image.close()
        }
    }

    override fun close() {
        embedder.close()
        buffer = null
    }
}

/**
 * The photo's whole path through the app, kept in memory: turn it upright, take the centre square (CLIP's crop),
 * scale it to [FoodEmbedder.INPUT], embed, and recycle every bitmap, the camera's included. Nothing is written
 * to a file at any step, and the caller keeps only the embedding.
 */
object PhotoPipeline {
    fun embed(photo: Bitmap, rotationDegrees: Int, embedder: FoodEmbedder): FloatArray {
        var square: Bitmap? = null
        try {
            square = square(photo, rotationDegrees)
            return embedder.embed(square)
        } finally {
            if (square != null && square !== photo) square.recycle()
            photo.recycle()
        }
    }

    /**
     * The centre square of [photo], turned by [rotationDegrees] and scaled to [size]. Big photos are first halved
     * (each halving with the filter is a 2 × 2 average) until the last step is under 2×, so the final bilinear scale
     * doesn't alias the way one 960 → 224 jump would; CLIP itself resizes with an antialiased filter.
     */
    fun square(photo: Bitmap, rotationDegrees: Int, size: Int = FoodEmbedder.INPUT): Bitmap {
        var cur = photo
        try {
            while (minOf(cur.width, cur.height) >= 2 * size) {
                val next = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
                if (cur !== photo && next !== cur) cur.recycle()
                cur = next
            }
            val side = minOf(cur.width, cur.height)
            val x = (cur.width - side) / 2
            val y = (cur.height - side) / 2
            val m = Matrix().apply {
                val s = size.toFloat() / side
                postScale(s, s)
                postRotate(rotationDegrees.toFloat())
            }
            val out = Bitmap.createBitmap(cur, x, y, side, side, m, true)
            if (cur !== photo && cur !== out) cur.recycle()
            cur = photo // nothing of ours left to free on the way out
            // A rotation can leave a pixel of rounding; the model needs exactly size × size.
            if (out.width == size && out.height == size && out.config == Bitmap.Config.ARGB_8888) return out
            var fixed = Bitmap.createScaledBitmap(out, size, size, true)
            if (fixed.config != Bitmap.Config.ARGB_8888) {
                val copy = fixed.copy(Bitmap.Config.ARGB_8888, false)
                if (fixed !== out) fixed.recycle()
                fixed = copy
            }
            if (fixed !== out && out !== photo) out.recycle()
            return fixed
        } finally {
            // An error (out of memory) half way: free the halved copy; [photo] stays the caller's to recycle.
            if (cur !== photo) cur.recycle()
        }
    }
}
