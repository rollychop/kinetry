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
 * downloaded int8 TinyCLIP image tower, IMAGE mode on the CPU (XNNPACK), L2-normalised float output. The model
 * file is memory-mapped, not copied.
 */
class MediaPipeFoodEmbedder(context: Context, model: File) : FoodEmbedder {
    private val embedder: ImageEmbedder

    init {
        val buffer = RandomAccessFile(model, "r").use { raf -> raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length()) }
        val options = ImageEmbedder.ImageEmbedderOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(buffer).setDelegate(Delegate.CPU).build())
            .setRunningMode(RunningMode.IMAGE)
            .setL2Normalize(true)
            .setQuantize(false)
            .build()
        embedder = ImageEmbedder.createFromOptions(context, options)
    }

    override fun embed(square: Bitmap): FloatArray {
        val image = BitmapImageBuilder(square).build()
        try {
            return embedder.embed(image).embeddingResult().embeddings()[0].floatEmbedding()
        } finally {
            image.close()
        }
    }

    override fun close() = embedder.close()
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

    /** The centre square of [photo], turned by [rotationDegrees] and scaled to [size], in one bitmap copy. */
    fun square(photo: Bitmap, rotationDegrees: Int, size: Int = FoodEmbedder.INPUT): Bitmap {
        val side = minOf(photo.width, photo.height)
        val x = (photo.width - side) / 2
        val y = (photo.height - side) / 2
        val m = Matrix().apply {
            val s = size.toFloat() / side
            postScale(s, s)
            postRotate(rotationDegrees.toFloat())
        }
        val out = Bitmap.createBitmap(photo, x, y, side, side, m, true)
        // A rotation can leave a pixel of rounding; the model needs exactly size × size.
        if (out.width == size && out.height == size && out.config == Bitmap.Config.ARGB_8888) return out
        var fixed = Bitmap.createScaledBitmap(out, size, size, true)
        if (fixed.config != Bitmap.Config.ARGB_8888) {
            val copy = fixed.copy(Bitmap.Config.ARGB_8888, false)
            if (fixed !== out) fixed.recycle()
            fixed = copy
        }
        if (fixed !== out) out.recycle()
        return fixed
    }
}
