package app.klabs.kinetry.camera

/**
 * Frames per second and inference time for the performance overlay (Settings → Camera coach →
 * Show performance). FPS counts detector results over the last second; inference is a moving average.
 * Not thread-safe: use it from the pipeline's one thread.
 */
class FrameStats(private val windowMs: Long = 1000) {
    private val times = ArrayDeque<Long>()
    private var avgInference = Double.NaN

    /** Records a result at [tMs] that took [inferenceMs] from frame to result. */
    fun record(tMs: Long, inferenceMs: Long) {
        times.addLast(tMs)
        while (times.isNotEmpty() && tMs - times.first() > windowMs) times.removeFirst()
        val ms = inferenceMs.coerceAtLeast(0).toDouble()
        avgInference = if (avgInference.isNaN()) ms else avgInference + (ms - avgInference) * ALPHA
    }

    /** Results in the last [windowMs] (counting both ends of a full window). */
    val fps: Float
        get() {
            if (times.size < 2) return times.size.toFloat()
            val span = times.last() - times.first()
            return if (span <= 0) times.size.toFloat() else (times.size - 1) * 1000f / span
        }

    /** Average inference time in ms (0 before the first result). */
    val inferenceMs: Float get() = if (avgInference.isNaN()) 0f else avgInference.toFloat()

    fun reset() {
        times.clear(); avgInference = Double.NaN
    }

    private companion object {
        const val ALPHA = 0.1
    }
}
